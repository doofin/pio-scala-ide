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