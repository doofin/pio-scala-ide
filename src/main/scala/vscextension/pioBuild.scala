package vscextension

import typings.vscode.mod as vscode
import vscextension.pioTasks.runAndFocusError
import vscextension.pioTasks.taskPioRun

import scala.concurrent.ExecutionContext.Implicits.global
import scala.util.Failure
import scala.util.Success

object pioBuild {
  def buildProject(): Unit = {
    val projDir =
      pioProjectDiscovery
        .findProjectDirs()

    projDir
      .onComplete {
        case Success(projectDirs) =>
          projectDirs match {
            case Seq() =>
              vscode.window.showErrorMessage(
                "pio-scala: No PlatformIO project found. Open a workspace containing platformio.ini."
              )
            case Seq(projectDir) =>
              runBuild(projectDir)
            case dirs =>
              pioProjectDiscovery
                .selectProject(
                  dirs,
                  "Select PlatformIO project to build",
                  "Choose a project containing platformio.ini"
                )
                .onComplete {
                  case Success(Some(projectDir)) => runBuild(projectDir)
                  case Success(None)             => ()
                  case Failure(error)            =>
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
    val task = taskPioRun(projectDir)
    runAndFocusError(task, projectDir).failed
      .foreach { error =>
        vscode.window.showErrorMessage(s"${task.name}: $error")
      }

  }
}
