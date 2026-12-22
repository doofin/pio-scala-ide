package vscextension

import scala.concurrent.ExecutionContext.Implicits.global

import scala.scalajs.js.JSConverters.*
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

import pioEnv.*

object pioEnv {
  val statusPrefix = "pio env:"
  val projectConfigGlob = "**/platformio.ini"
  val ignoredPathsGlob = "**/{.git,node_modules,.pio}/**"
  val openConfigLabel = "Open platformio.ini"

  private def showEnvironmentPicker(
      items: js.Array[vscode.QuickPickItem]
  ): Future[Option[vscode.QuickPickItem]] = {
    val picker = vscode.window.createQuickPick[vscode.QuickPickItem]()
    picker.title = "pio quick actions"
    picker.placeholder = "set default environment or open platformio.ini"
    picker.items = items

    val result = Promise[Option[vscode.QuickPickItem]]()
    picker.onDidAccept { _ =>
      result.trySuccess(picker.selectedItems.iterator.toSeq.headOption)
      picker.hide()
    }
    picker.onDidHide { _ =>
      result.trySuccess(None)
      picker.dispose()
    }
    picker.show()
    result.future
  }

  def readConfig(projectDir: String): Future[vscode.TextDocument] =
    vscode.workspace
      .openTextDocument(
        vscode.Uri.file(pathMod.join(projectDir, "platformio.ini"))
      )
      .toFuture

  def selectProject(projectDirs: Seq[String]): Future[Option[String]] =
    projectDirs match {
      case Seq() =>
        vscode.window.showErrorMessage(
          "pioScala: No PlatformIO project found. Open a workspace containing platformio.ini."
        )
        Future.successful(None)
      case Seq(projectDir) =>
        Future.successful(Some(projectDir))
      case dirs =>
        vscode.window
          .showQuickPick(
            js.Array(dirs*),
            vscode
              .QuickPickOptions()
              .setTitle("Select PlatformIO project")
              .setPlaceHolder("Choose a project to update")
          )
          .toFuture
          .map(_.toOption)
    }

  def findProjectDirs(): Future[Seq[String]] =
    vscode.workspace
      .findFiles(projectConfigGlob, ignoredPathsGlob, 100)
      .toFuture
      .map { configFiles =>
        configFiles.iterator
          .map(configFile => pathMod.dirname(configFile.fsPath))
          .toSeq
          .distinct
          .sorted
      }

  def getDefaultEnvironment(
      defaults: Seq[String]
  ): Option[String] =
    defaults match {
      case Seq(environment) => Some(environment)
      case _                => None
    }

  def envPickerItems(
      envs: Seq[String]
  ) = {
    val openConfig =
      vscode
        .QuickPickItem(label = openConfigLabel)
    val environmentItems =
      envs.map(e => vscode.QuickPickItem(e))
    openConfig +: environmentItems
  }

  private[vscextension] def openConfigChoiceLabel: String = openConfigLabel

  case class State(selectedProject: Option[String])
}

/** Manages the PlatformIO environment selection and status display in the VS Code extension.
  *
  * @param mainStatusItem
  *   The status bar item displaying the current environment.
  * @param uploadMonitorStatusItem
  *   The status bar item for the upload monitor.
  */
final class pioEnv(
    mainStatusItem: vscode.StatusBarItem,
    uploadMonitorStatusItem: vscode.StatusBarItem
) {
  private var state = State(None)

  def setDefaultEnv(): Unit =
    findProjectDirs()
      .flatMap { projectDirs =>
        selectProject(projectDirs).flatMap {
          case Some(projectDir) => chooseEnvironment(projectDir)
          case None             => Future.successful(())
        }
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(
          s"pioScala: Could not change the default environment: $error"
        )
      }

  def chooseEnvironment(projectDir: String): Future[Unit] =
    readConfig(projectDir).flatMap { document =>
      val environments = PioIniParser.environments(document.getText())
      val envItems = envPickerItems(environments)

      showEnvironmentPicker(envItems.toJSArray)
        .flatMap {
          case Some(item) if item.label.contains(openConfigLabel) =>
            // open platformio.ini
            state = state.copy(selectedProject = Some(projectDir))
            refreshStatus()
            vscode.window.showTextDocument(document).toFuture.map(_ => ())
          case Some(item) =>
            updateDefaultEnvironment(document, item.label, projectDir)
          case None =>
            Future.successful(())
        }
    }
  def refreshStatus(): Unit =
    findProjectDirs()
      .map { projectDirs =>
        val project =
          state.selectedProject.filter(projectDirs.contains).orElse {
            if (projectDirs.size == 1) Some(projectDirs.head) else None
          }
        state = state.copy(selectedProject = project)

        project match {
          case Some(projectDir) =>
            readConfig(projectDir)
              .map { document =>
                val defenv =
                  PioIniParser.defaultEnvironments(document.getText()).headOption

                val envStr = defenv.getOrElse("(not set)")
                mainStatusItem.text = s"$statusPrefix $envStr"
                mainStatusItem.tooltip =
                  s"Default environment for ${pathMod.basename(projectDir)}. Click to change."
                updateUploadMonitorStatus(projectDir, defenv)
              }
              .failed
              .foreach { error =>
                uploadMonitorStatusItem.hide()
                vscode.window.showErrorMessage(
                  s"pioScala: Could not read platformio.ini: $error"
                )
              }
          case None =>
            mainStatusItem.text =
              if (projectDirs.isEmpty) "pio: No project"
              else "pio: Select project"

        }
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(
          s"pioScala: Could not find PlatformIO projects: $error"
        )
      }

  private def updateDefaultEnvironment(
      document: vscode.TextDocument,
      environment: String,
      projectDir: String
  ): Future[Unit] = {
    val originalText = document.getText()
    val updatedText =
      PioIniParser.setDefaultEnvironment(originalText, environment)
    val fullRange = new vscode.Range(
      new vscode.Position(0, 0),
      document.positionAt(originalText.length)
    )
    val edit = new vscode.WorkspaceEdit()
    edit.replace(document.uri, fullRange, updatedText)

    vscode.workspace.applyEdit(edit).toFuture.flatMap { applied =>
      if (!applied)
        Future.failed(new Exception("VS Code rejected the platformio.ini edit"))
      else {
        document.save().toFuture.flatMap { saved =>
          if (!saved)
            Future.failed(new Exception("Could not save platformio.ini"))
          else {
            state = state.copy(selectedProject = Some(projectDir))
            mainStatusItem.text = s"pioScala: $environment"
            mainStatusItem.tooltip =
              s"Default environment for ${pathMod.basename(projectDir)}. Click to change."
            updateUploadMonitorStatus(projectDir, Some(environment))
            pioClangd
              .importForEnvironment(projectDir, environment)
              .recover { case error =>
                vscode.window.showErrorMessage(
                  s"pioScala: Could not import the clangd compilation database: $error"
                )
                ()
              }
          }
        }
      }
    }
  }

  /** activate or update the upload & monitor status for the current project and default
    * environments
    *
    * @param projectDir
    * @param defaultEnvs
    *   the sequence of default environments for the project
    */
  private def updateUploadMonitorStatus(
      projectDir: String,
      defaultEnvs: Option[String]
  ): Unit =
    defaultEnvs.foreach(env => statusBar.updUploadItem(uploadMonitorStatusItem, projectDir, env))

}
