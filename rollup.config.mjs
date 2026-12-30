export default {
  input: 'dist/esm/index.js',
  output: [
    {
      file: 'dist/plugin.js',
      format: 'iife',
      name: 'capacitorBarcodeScanner',
      globals: {
        '@capacitor/core': 'capacitorExports',
      },
      plugins: [
        {
          name: 'native-surface-browser-global',
          renderDynamicImport({ targetModuleId }) {
            if (targetModuleId === '@capgo/capacitor-native-surface') {
              return { left: 'Promise.resolve(', right: ').then(() => globalThis.capacitorNativeSurface)' };
            }
          },
        },
      ],
      sourcemap: true,
      inlineDynamicImports: true,
    },
    {
      file: 'dist/plugin.cjs.js',
      format: 'cjs',
      sourcemap: true,
      inlineDynamicImports: true,
    },
  ],
  external: ['@capacitor/core', '@capgo/capacitor-native-surface'],
};
