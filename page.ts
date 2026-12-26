import { startAgent } from '@moksha/page';
import module from './site/module.ts';

/** This file runs inside the website, in browser tabs the person does not see. README.md says what each part does. */
startAgent(module);
