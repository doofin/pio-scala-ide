# migration to scala
migration of src-ref/pioarduino-vscode-ide/ to pio-scala-ide(scala)

our project name is pio-scala, so each command should prefix with pio-scala 

principles:
- use metals mcp 
- use com.ecofunctor.vsc libraries whenever possible
- pio test project is src-ref/32f401

1st step: 
- analyze the existing code under src-ref/pioarduino-vscode-ide/ and write down the key functionalities and components that need to be migrated to pio-scala-ide in a new document.
- [x] first MVP should be able to build the pio project. assuming pio command-line is already installed and available. the reference pio project is src-ref/32f401. Use **pio-scala: Build PlatformIO Project**; it finds `platformio.ini` in the open workspace and runs `pio run` in a VS Code terminal.
- [x] implement document symbol provider for platformio.ini(in a new file). for now, only like this [env:blackpill_f401ce] and [platformio] (sections within square brackets). Added a Scala unit test for supported sections and their ranges.
. also write a scala unit test for it.
- [x] implement code lens for platformio.ini sections, to upload filesystem images when the section starts with [env:...]. Also add an integration test for it.
- [x] think how we can complement/improve over the existing pioarduino-vscode-ide, like more automation, more features, better integration with VS Code,etc. write a new doc, mentioning already implemented features(code lenses, document symbol provider, etc): [pio-scala product opportunities](./pio-scala-product-opportunities.md).

2nd step:
- let users setup a shortcut to quickly open platformio.ini file
- able to quickly setup the default environment via quick pick. show the current default environment in the status bar. when clicked, allow the user to change the default environment.
- map error messages from the PlatformIO CLI(like the LOC of the error of the source file) to VS Code diagnostics immediately
- [x] introduced an error in `src-ref/32f401-err`; `pio run` reports `src/main.cpp:21:2`, and the build task now maps GCC errors to VS Code diagnostics using the PlatformIO matcher.
- [x] focus to the first build error in the diagnostics list after the build task completes, open its source file, and move the cursor to the error location.
- focus to the first error in file only work after some delay or after several build task executions. add debug logs to help and fix.
- make the specfic errs in the task output stand out, so users can quickly identify and address them(with a dialog, a persistent notification, etc?), or don't let the task output scroll past the error message.
- use vsc progress notifications api to show the progress of long-running tasks like build, upload, and write filesystem actions.
- [x] make `scala-pure` a separate sbt project under `src/main/scala-pure`; its parser tests pass with `sbt test`.
- write filesystem: shall we build the filesystem first and then write the filesystem?
- [x] add `buildfs` before `uploadfs` and change the code lens to **Build & Write FS**.
- [x] add a bottom-right status bar item showing `pioScala: <current default environment>`; clicking it lets users choose an environment and updates `platformio.ini`.
- is npm test ok? run `npm test` to see
- [x] make the Mocha facade more complete with assertions, etc, and use mocha for integration test of pioDiagnostics
- [x] add a code lens "upload & monitor" for sections starting with [env:...] in platformio.ini
- [x] add an button "open platformio.ini" at the top of the quick pick(triggered by the status bar item)
- [x] let upload & monitor also jump to the error location in the source file
- DiagnosticCollection + Custom Execution / Output Parsing (Most Flexible)

- Instead of relying on VS Code's regex matcher, create a vscode.DiagnosticCollection, run your command (or hook into CustomExecution), parse stdout/stderr with your own Scala regexes, and push vscode.Diagnostic objects directly to the Problems panel.

3rd step:
- expand/shrink selection for platformio.ini file(port the parser from the old project?)
- investigate the clang-based tooling, which seems not well supported by the original pio extension
- ok do it, remember to modularize the code