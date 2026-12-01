# migration to scala
migration of src-ref/pioarduino-vscode-ide/ to pio-scala-ide(scala)

our project name is pio-scala, so each command should prefix with pio-scala 

principles:
- use metals mcp 
- use com.ecofunctor.vsc libraries whenever possible
- pio test project is src-ref/32f401

1st step: 
- analyze the existing code under src-ref/pioarduino-vscode-ide/ and write down the key functionalities and components that need to be migrated to pio-scala-ide in a new document.
- first MVP should be able to build the pio project. assuming pio command-line is already installed and available. the reference project is src-ref/32f401