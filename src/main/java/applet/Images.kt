package applet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import android.security.keystore.KeyPermanentlyInvalidatedException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Written out by hand, since rows ask for it while they are drawn and a formatter for every byte takes far longer than the hash. */
internal fun digest(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    val out = CharArray(bytes.size * 2)
    bytes.forEachIndexed { at, byte -> out[at * 2] = HEX[byte.toInt() shr 4 and 15]; out[at * 2 + 1] = HEX[byte.toInt() and 15] }
    return String(out)
}
private const val HEX = "0123456789abcdef"

/** The servers YouTube keeps its pictures on. */
private val SERVERS = setOf("i.ytimg.com", "i1.ytimg.com", "i2.ytimg.com", "i3.ytimg.com", "i4.ytimg.com", "i9.ytimg.com", "yt3.ggpht.com", "yt4.ggpht.com", "yt3.googleusercontent.com", "lh3.googleusercontent.com", "www.gstatic.com")

/**
 * The pictures of one account. They are fetched without cookies, decoded at the size they are drawn, and kept in a
 * folder of that account alone. What somebody looked at says much about them, so the files are encrypted.
 */
class Images(cache: File, owner: String, scope: CoroutineScope, private val memoryOnly: Boolean = false) {
    private val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private val memory = object : LruCache<String, ImageBitmap>(MEMORY_MAX) { override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 }
    private val root = File(cache, "pictures")
    private val folder = File(root, digest(owner))
    private val vault by lazy { Vault(File(folder, "key"), renews = true) }
    private val loading = HashMap<String, Deferred<ImageBitmap?>>()
    private val fetching = Semaphore(8)
    private val decoding = Semaphore(2)

    /** What was written since old files were last put away. */
    private val written = AtomicLong()

    init { if (!memoryOnly) this.scope.launch(Dispatchers.IO) { tidy() } }

    /** Keeps this folder and all of them together within their limits. The files that were used last stay. */
    private fun tidy() = synchronized(Images) {
        trim(folder.listFiles().orEmpty().asList(), DISK_MAX)
        trim(root.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().asList() }, DISK_MAX * 2)
    }

    /** Nearly equal widths share one decoded picture. */
    private fun name(url: String, width: Int) = "$url ${(width + 63) / 64 * 64}"

    fun ready(url: String, width: Int): ImageBitmap? = if (url.isEmpty()) null else memory.get(name(url, width))

    suspend fun load(url: String, width: Int): ImageBitmap? {
        if (url.isEmpty()) return null
        val name = name(url, width)
        memory.get(name)?.let { return it }
        // A row can leave the screen while its picture arrives. The picture is kept, since the row often comes back.
        val work = loading.getOrPut(name) { scope.async { try { read(url, (width + 63) / 64 * 64)?.also { memory.put(name, it) } } finally { loading.remove(name) } } }
        return work.await()
    }

    /** Fetches what is about to be scrolled to. */
    fun soon(url: String, width: Int) { if (url.isNotEmpty() && ready(url, width) == null) scope.launch { load(url, width) } }

    fun trim() = memory.evictAll()

    /** Returns once nothing here writes any more, so that what is erased next stays erased. */
    suspend fun close() { scope.coroutineContext.job.cancelAndJoin(); trim() }

    private suspend fun read(url: String, width: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        if (memoryOnly) {
            val bytes = fetching.withPermit { fetch(url) } ?: return@withContext null
            return@withContext decoding.withPermit { runCatching { decode(bytes, width).apply { prepareToDraw() }.asImageBitmap() }.getOrNull() }
        }
        val file = File(folder, digest(url))
        val kept = runCatching { file.takeIf { it.exists() }?.let { vault.open(it.readBytes()) }?.also { file.setLastModified(System.currentTimeMillis()) } }.getOrNull()
        val bytes = kept ?: fetching.withPermit { fetch(url) }?.also { fresh -> scope.launch(Dispatchers.IO) { keep(file, fresh) } } ?: return@withContext null
        decoding.withPermit { runCatching { decode(bytes, width).apply { prepareToDraw() }.asImageBitmap() }.onFailure { file.delete() }.getOrNull() }
    }

    private fun keep(file: File, bytes: ByteArray) {
        runCatching {
            folder.mkdirs()
            val part = File.createTempFile("part", null, folder)
            part.writeBytes(vault.seal(bytes))
            part.renameTo(file)
            if (written.addAndGet(bytes.size.toLong()) > DISK_MAX / 8) { written.set(0); tidy() }
        }
    }

    /** One visible preview at a time. Never put the animation into the thumbnail cache. */
    @androidx.annotation.RequiresApi(28)
    suspend fun preview(url: String, may: () -> Boolean): android.graphics.drawable.AnimatedImageDrawable? = withContext(Dispatchers.IO) {
        val bytes = fetching.withPermit { fetch(url, may) } ?: return@withContext null
        ensureActive()
        decoding.withPermit {
            runCatching {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                    require(info.isAnimated && info.size.width in 1..1920 && info.size.height in 1..1080)
                    if (info.size.width > 480) decoder.setTargetSize(480, (info.size.height * 480 / info.size.width).coerceAtLeast(1))
                } as? android.graphics.drawable.AnimatedImageDrawable
            }.getOrNull()
        }
    }

    /** [may] is asked before each try. */
    private suspend fun fetch(url: String, may: () -> Boolean = { true }): ByteArray? {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.userInfo != null || uri.host !in SERVERS) return null
        repeat(2) { attempt ->
            currentCoroutineContext().ensureActive()
            if (!may()) return null
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 8_000
                connection.readTimeout = 12_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "image/webp,image/*")
                val status = connection.responseCode
                // A body read to its end leaves the connection open for the next picture.
                if (status == 200 && connection.contentLengthLong <= BYTES_MAX) connection.inputStream.use(::whole)?.let { return it }
                connection.disconnect()
                if (status < 500) return null
            } catch (_: java.io.IOException) { if (attempt == 0) delay(400) }
        }
        return null
    }

    /** Not every answer says how long it is, so what arrives is counted. */
    private fun whole(from: InputStream): ByteArray? {
        val into = ByteArrayOutputStream()
        val part = ByteArray(16 shl 10)
        while (true) {
            val read = from.read(part)
            if (read < 0) return into.toByteArray()
            if (into.size() + read > BYTES_MAX) return null
            into.write(part, 0, read)
        }
    }

    private fun decode(bytes: ByteArray, width: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val scale = width.toFloat() / info.size.width
            if (scale < 1f) decoder.setTargetSize(width, (info.size.height * scale).roundToInt().coerceAtLeast(1))
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var step = 1
        while (bounds.outWidth / (step * 2) >= width) step *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = step })
    }

    companion object {
        private const val MEMORY_MAX = 16 shl 20
        private const val DISK_MAX = 64L shl 20
        private const val BYTES_MAX = 12L shl 20

        private fun trim(files: List<File>, most: Long) {
            var held = 0L
            // A picture that is shown meanwhile gets a new time, and a sort fails when times change under it.
            for ((file) in files.filter { it.name != "key" }.map { it to it.lastModified() }.sortedByDescending { it.second }) { held += file.length(); if (held > most) file.delete() }
        }

        /** Without its key file nothing of a folder can be read again, so that goes first. False when something is left. */
        fun erase(cache: File, owner: String) = File(File(cache, "pictures"), digest(owner)).let { File(it, "key").delete(); it.deleteRecursively() }
    }
}

/**
 * Encrypts files with a key of their own, which the phone's keystore keeps sealed. Only a vault that [renews] may take a
 * new key when the old one cannot be read, because everything written before is lost with it. Any other one fails then.
 * It fails as well when its key is gone while something that it sealed is still there, which [used] knows.
 */
class Vault(private val file: File, private val renews: Boolean = false, private val used: () -> Boolean = { false }) {
    private val random = SecureRandom()
    private val key: SecretKey by lazy {
        // When the keystore just does not answer, this fails and is tried again the next time.
        val kept = if (file.length() == 0L) null else try {
            cipher(Cipher.DECRYPT_MODE, master(), file.readBytes().also { check(it.size > 28) })
        } catch (broken: Exception) {
            val forGood = broken is AEADBadTagException || broken is KeyPermanentlyInvalidatedException || broken is IllegalStateException
            if (!renews || !forGood) throw broken
            null
        }
        check(kept != null || renews || !used()) { "The key is gone" }
        SecretKeySpec(kept ?: ByteArray(16).also { fresh ->
            random.nextBytes(fresh)
            file.parentFile?.mkdirs()
            val lock = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, master()) }
            val part = File(file.path + ".part")
            part.writeBytes(lock.iv + lock.doFinal(fresh))
            check(part.renameTo(file))
        }, "AES")
    }

    fun seal(bytes: ByteArray): ByteArray {
        val start = ByteArray(12).also(random::nextBytes)
        return start + Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, start)) }.doFinal(bytes)
    }

    fun open(bytes: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE, key, bytes)

    fun lock(text: String): String = Base64.encodeToString(seal(text.toByteArray()), Base64.NO_WRAP)
    /** Null when it is not something this key has locked. It throws when the key cannot be had now. */
    fun unlock(text: String?): String? = text?.takeIf(String::isNotEmpty)?.let { key; runCatching { String(open(Base64.decode(it, Base64.NO_WRAP))) }.getOrNull() }

    private fun cipher(mode: Int, key: SecretKey, bytes: ByteArray): ByteArray =
        Cipher.getInstance(MODE).apply { init(mode, key, GCMParameterSpec(128, bytes, 0, 12)) }.doFinal(bytes, 12, bytes.size - 12)

    companion object {
        /** For what the applet writes down about its accounts: their names, and what they searched for. */
        fun notes(context: Context) = Vault(File(context.noBackupFilesDir, "notes.key")) { noted(context) }

        /** Whether one of those notes is there. The first builds wrote the accounts down as they are, so such a list needs no key. */
        private fun noted(context: Context): Boolean {
            fun words(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE).all.filterValues { it is String && it.isNotEmpty() }
            if (words("people")["all"].let { it != null && !(it as String).startsWith("[") }) return true
            // When the folder cannot be read, nobody can say that there is none.
            val kept = checkNotNull(File(context.dataDir, "shared_prefs").let { if (it.exists()) it.list() else emptyArray() })
            return kept.filter { it.startsWith("desk-") }.any { file -> words(file.substringBefore(".xml")).keys.any { it == "past" || it.startsWith("comment ") } }
        }
        private const val MODE = "AES/GCM/NoPadding"
        private const val NAME = "pictures"
        @Synchronized private fun master(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(NAME, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
        }
    }
}

val LocalImages = staticCompositionLocalOf<Images?> { null }
/** Where the picture of each account on this phone is kept. */
val LocalAlbum = staticCompositionLocalOf<(Person) -> Images?> { { null } }

/** Draws a picture cropped to its place. Only drawing runs again when it arrives. */
@Composable
fun Picture(url: String, width: Int, modifier: Modifier = Modifier, shape: Shape = RectangleShape, label: String = "", fit: Boolean = false, bed: Color = colors.skeleton) {
    val images = LocalImages.current
    val picture = remember(url, width) { mutableStateOf(images?.ready(url, width)) }
    val shown = remember(url) { Animatable(if (picture.value == null) 0f else 1f) }
    val idle = LocalIdle.current
    LaunchedEffect(url, width) {
        if (picture.value == null && images != null) {
            if (idle.value) snapshotFlow { idle.value }.first { !it }
            picture.value = images.load(url, width)
            shown.animateTo(1f, Motion.quick())
        }
    }
    Canvas(modifier.then(if (label.isEmpty()) Modifier else Modifier.semantics { contentDescription = label }).clip(shape)) {
        // A picture that hides all of its bed is drawn without one.
        if (!(!fit && shown.value == 1f && picture.value?.asAndroidBitmap()?.hasAlpha() == false)) drawRect(bed)
        val image = picture.value ?: return@Canvas
        val scale = (size.width / image.width).let { across -> (size.height / image.height).let { down -> if (fit) minOf(across, down) else maxOf(across, down) } }
        val seen = IntSize((size.width / scale).roundToInt().coerceAtMost(image.width), (size.height / scale).roundToInt().coerceAtMost(image.height))
        // What is cut out goes over the whole place, since its own rounded size can leave a line of it bare.
        val drawn = if (fit) IntSize((seen.width * scale).roundToInt(), (seen.height * scale).roundToInt()) else IntSize(size.width.roundToInt(), size.height.roundToInt())
        drawImage(image, IntOffset((image.width - seen.width) / 2, (image.height - seen.height) / 2), seen,
            IntOffset(((size.width - drawn.width) / 2).roundToInt(), ((size.height - drawn.height) / 2).roundToInt()), drawn, alpha = shown.value, filterQuality = FilterQuality.Low)
    }
}
