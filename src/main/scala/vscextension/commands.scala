package vscextension

import typings.vscode.mod as vscode

import scala.collection.immutable
import scala.scalajs.js

import com.ecofunctor.vsc.facade.vscodeUtils.*

/** Commands are actions that a user can invoke in the vscode extension with command palette
  * (ctrl+shift+p).
  *
  * This object registers all the commands in the extension.
  */
object commands {
  // Store all the commands here
  def registerAllCommands(context: vscode.ExtensionContext) = {
    val cmds =
      Seq(
        (pioCommands.buildProject, (_: Any) => pio.buildProject()),
        (pioCommands.uploadAndMonitorDefault, (_: Any) => pio.uploadAndMonitorDefault()),
        (
          pioCommands.importClangdCompilationDatabase,
          (_: Any) => pioClangd.clangImport()
        )
      )

    // register the commands
    cmds foreach { (name, fun) =>
      context.pushDisposable(
        vscode.commands.registerCommand(name, fun)
      )
    }
  }

}
