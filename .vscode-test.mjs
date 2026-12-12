import { join } from 'node:path';
import { defineConfig } from '@vscode/test-cli';

export default defineConfig({
  files: 'out/test/**/*.test.js',
  version: '1.147.0', // fix VS Code version
  workspaceFolder: join(process.cwd(), 'test-res', '32f401-err'),
  installExtensions: ['llvm-vs-code-extensions.vscode-clangd'],
  launchArgs: [
    '--disable-telemetry',
    '--disable-gpu',
    '--hidden-window' // Keeps the test instance hidden or minimized off-screen
  ],
  mocha: {
    timeout: 15000
  }
});

