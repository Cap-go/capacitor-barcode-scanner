import { expect, mock, test } from 'bun:test';

test('live scan events preserve fractional and cropped canvas coordinates for the matching surface', async () => {
  let emit;
  mock.module('@capacitor/core', () => ({
    registerPlugin: () => ({
      async addListener(name, callback) {
        expect(name).toBe('barcodeScanned');
        emit = callback;
        return { async remove() {} };
      },
    }),
  }));
  mock.module('@capgo/capacitor-native-surface', () => ({
    NativeSurfaceClient: class {
      async start() {}
      async stop() {}
    },
  }));
  const { BarcodeScannerSurface } = await import('../src/barcode-scanner-surface.ts');
  const events = [];
  const scanner = new BarcodeScannerSurface({}, { onBarcodeScanned: (event) => events.push(event) });
  await scanner.start();
  try {
    const barcodes = [{ cornerPoints: [[1.5, -90], [960, 630]] }];
    emit({ surfaceId: 'other', barcodes });
    emit({ surfaceId: scanner.surfaceId, barcodes });
    expect(events.map((event) => event.barcodes[0].cornerPoints)).toEqual([[[1.5, -90], [960, 630]]]);
  } finally {
    await scanner.stop();
  }
});
