import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { runInNewContext } from 'node:vm';

// Exercise both published bundles without a browser or native bridge.
assert.ok(createRequire(import.meta.url)('../dist/plugin.cjs.js').BarcodeScanner);
let registered;
let release;
let listeners = 0;
let clients = 0;
let fail = false;
const registering = new Promise((resolve) => {
  registered = resolve;
});
const gate = new Promise((resolve) => {
  release = resolve;
});
const context = {
  capacitorExports: {
    WebPlugin: class {},
    registerPlugin: () => ({
      async addListener() {
        registered();
        await gate;
        listeners++;
        return {
          async remove() {
            listeners--;
          },
        };
      },
    }),
  },
};
runInNewContext(readFileSync(new URL('../dist/plugin.js', import.meta.url), 'utf8'), context);
context.capacitorNativeSurface = {
  NativeSurfaceClient: class {
    constructor(canvas, options) {
      if (options.useWorker) {
        assert.ok(!canvas.transferred);
        canvas.transferred = true;
      }
    }
    async start() {
      clients++;
      if (fail) throw new Error('startup failed');
    }
    async stop() {
      clients--;
    }
  },
};
const { BarcodeScannerSurface } = context.capacitorBarcodeScanner;
const scanner = new BarcodeScannerSurface({}, { onBarcodeScanned() {} });
const first = scanner.start();
assert.equal(scanner.start(), first);
await registering;
const stop = scanner.stop();
release();
await Promise.all([first, stop]);
assert.deepEqual([listeners, clients], [0, 0]);
fail = true;
await assert.rejects(scanner.start(), /startup failed/);
assert.deepEqual([listeners, clients], [0, 0]);
fail = false;
await scanner.start();
await Promise.all([scanner.stop(), scanner.start()]);
assert.deepEqual([listeners, clients], [1, 1]);
await scanner.stop();
assert.deepEqual([listeners, clients], [0, 0]);
const worker = new BarcodeScannerSurface({}, { useWorker: true });
await worker.start();
await worker.stop();
await assert.rejects(worker.start(), /new canvas/);
