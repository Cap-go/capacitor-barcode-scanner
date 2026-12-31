import type { CapacitorConfig } from '@capacitor/cli';

import pkg from './package.json';

const config: CapacitorConfig = {
  appId: 'app.capgo.barcodescanner',
  appName: '@capgo/capacitor-barcode-scanner',
  webDir: 'dist',
  plugins: {
    BarcodeScanner: {
      nativeSurface: true,
    },
    CapacitorUpdater: {
      appId: 'app.capgo.barcodescanner',
      autoUpdate: true,
      autoSplashscreen: true,
      directUpdate: 'always',
      defaultChannel: 'production',
      version: pkg.version,
    },
  },
};

export default config;
