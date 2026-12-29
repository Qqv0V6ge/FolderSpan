import {api} from './js-reexport-symbols.mjs';

// Compose scene tests create Skia surfaces without starting a ComposeViewport.
// Register the JS native symbols and wait for Skiko before the first test.
before(() => api.awaitSkiko);
