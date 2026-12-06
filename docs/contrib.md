# contributing

project structure:
- `src/main/scala`: contains the main VS Code extension code.
- `src/main/scala-pure`: contains pure Scala code, including the `PioIniParser.scala` file.
- `test/`: contains tests for the pure Scala code.
- `inteTest/`: contains integration tests for the VS Code extension.
- `build.sbt`: defines the `scala-pure` project and its settings.
- `package.json`: defines the VS Code extension and its contributions.
- `.vscode-test.mjs`: contains the VS Code test runner configuration.