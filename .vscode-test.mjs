import { defineConfig } from '@vscode/test-cli';

export default defineConfig({
  files: 'out/test/**/*.test.js',
  version: '1.147.0', // fix VS Code version
  workspaceFolder: process.cwd(),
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

