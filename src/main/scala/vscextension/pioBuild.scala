package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.util.Failure
import scala.util.Success
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

object pioBuild {
  private val projectConfigGlob = "**/platformio.ini"
  private val ignoredPathsGlob = "**/{.git,node_modules,.pio}/**"

  def buildProject(): Unit = {
    vscode.workspace
      .findFiles(projectConfigGlob, ignoredPathsGlob, 100)
      .toFuture
      .onComplete {
        case Success(configFiles) =>
          val projectDirs =
            configFiles.iterator
              .map(configFile => pathMod.dirname(configFile.fsPath))
              .toSeq
              .distinct
              .sorted

          projectDirs match {
            case Seq() =>
              vscode.window.showErrorMessage(
                "pio-scala: No PlatformIO project found. Open a workspace containing platformio.ini."
              )
            case Seq(projectDir) =>
              runBuild(projectDir)
            case dirs =>
              vscode.window
                .showQuickPick(
                  js.Array(dirs*),
                  vscode
                    .QuickPickOptions()
                    .setTitle("Select PlatformIO project to build")
                    .setPlaceHolder("Choose a project containing platformio.ini")
                )
                .toFuture
                .onComplete {
                  case Success(projectDir: String) => runBuild(projectDir)
                  case Success(_)                  => ()
                  case Failure(error)              =>
                    vscode.window.showErrorMessage(
                      s"pio-scala: Could not select a PlatformIO project: $error"
                    )
                }
          }
        case Failure(error) =>
          vscode.window.showErrorMessage(
            s"pio-scala: Could not search for PlatformIO projects: $error"
          )
      }
  }

  private def runBuild(projectDir: String): Unit = {
    val terminal = vscode.window.createTerminal(
      vscode
        .TerminalOptions()
        .setName(s"pio-scala Build: ${pathMod.basename(projectDir)}")
        .setCwd(projectDir)
    )
    terminal.show()
    terminal.sendText("pio run")
  }
}
