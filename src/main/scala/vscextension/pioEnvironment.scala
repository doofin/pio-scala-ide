package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode
import com.ecofunctor.vsc.facade.vscodeUtils.*

object pioEnvironment {
  val statusPrefix = "pio env:"
  val selectEnvCommandId = pioCommands.selectDefaultEnvironment
  val projectConfigGlob = "**/platformio.ini"
  val ignoredPathsGlob = "**/{.git,node_modules,.pio}/**"
  val openConfigLabel = "Open platformio.ini"
  val openConfigDescription = "Open this project's PlatformIO configuration"

  // mutable state for the status bar items and selected project
  var currMainStatusItem: Option[vscode.StatusBarItem] = None
  var currUploadMStatusItem: Option[vscode.StatusBarItem] = None
  var selectedProject: Option[String] = None

  def getDefaultEnvironment(
      defaults: Seq[String]
  ): Option[String] =
    defaults match {
      case Seq(environment) => Some(environment)
      case _                => None
    }

  def refreshStatus(): Unit =
    findProjectDirs()
      .map { projectDirs =>
        val project =
          selectedProject.filter(projectDirs.contains).orElse {
            if (projectDirs.size == 1) Some(projectDirs.head) else None
          }
        selectedProject = project

        project match {
          case Some(projectDir) =>
            readConfig(projectDir)
              .map { document =>
                val defenv =
                  PioIniParser.defaultEnvironments(document.getText()).headOption

                currMainStatusItem.foreach { item =>
                  val envStr = defenv.getOrElse("(not set)")
                  item.text = s"$statusPrefix $envStr"
                  item.tooltip =
                    s"Default environment for ${pathMod.basename(projectDir)}. Click to change."
                }
                updateUploadMonitorStatus(projectDir, defenv)
              }
              .failed
              .foreach { error =>
                currUploadMStatusItem.foreach(_.hide())
                vscode.window.showErrorMessage(
                  s"pioScala: Could not read platformio.ini: $error"
                )
              }
          case None =>
            currMainStatusItem.foreach { item =>
              item.text =
                if (projectDirs.isEmpty) "pio: No project"
                else "pio: Select project"
            }

        }
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(
          s"pioScala: Could not find PlatformIO projects: $error"
        )
      }

  def chooseDefaultEnvironment(): Unit =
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

  private def selectProject(projectDirs: Seq[String]): Future[Option[String]] =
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

  private def chooseEnvironment(projectDir: String): Future[Unit] =
    readConfig(projectDir).flatMap { document =>
      val environments = PioIniParser.environments(document.getText())
      showEnvironmentPicker(environmentPickerItems(environments))
        .flatMap {
          case Some(item) if item.description.toOption.contains(openConfigDescription) =>
            selectedProject = Some(projectDir)
            refreshStatus()
            vscode.window.showTextDocument(document).toFuture.map(_ => ())
          case Some(item) =>
            updateDefaultEnvironment(document, item.label, projectDir)
          case None =>
            Future.successful(())
        }
    }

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

  private[vscextension] def environmentPickerItems(
      environments: Seq[String]
  ): js.Array[vscode.QuickPickItem] = {
    val openConfig =
      vscode.QuickPickItem(openConfigLabel).setDescription(openConfigDescription)
    val environmentItems =
      environments.map(environment => vscode.QuickPickItem(environment))
    js.Array((openConfig +: environmentItems)*)
  }

  private[vscextension] def openConfigChoiceLabel: String = openConfigLabel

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
            selectedProject = Some(projectDir)
            currMainStatusItem.foreach { item =>
              item.text = s"pioScala: $environment"
              item.tooltip =
                s"Default environment for ${pathMod.basename(projectDir)}. Click to change."
            }
            updateUploadMonitorStatus(projectDir, Some(environment))
            Future.successful(())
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
  ): Unit = {

    (defaultEnvs, currUploadMStatusItem) match {
      case (Some(env), Some(uploadItem)) =>
        val updatedItem = statusBar
          .updUploadItem(uploadItem, projectDir, env)
        currUploadMStatusItem = Some(updatedItem)
        updatedItem.show()

      case _ =>

    }

    /* currUploadMStatusItem.foreach { uploadItem =>
      defaultEnvs match {
        case Some(environment) =>
          uploadItem.text = "$(arrow-down)"
          uploadItem.tooltip = s"Upload & monitor <$environment>"
          uploadItem.command = vscode
            .Command(
              title = s"Upload & Monitor ($environment)",
              command = pioCommands.uploadAndMonitor
            )
            .setArguments(js.Array(pio.UploadAndMonitorReq(projectDir, environment)))
          uploadItem.show()
        case None =>
          uploadItem.hide()
      }
    } */
  }

  private def readConfig(projectDir: String): Future[vscode.TextDocument] =
    vscode.workspace
      .openTextDocument(
        vscode.Uri.file(pathMod.join(projectDir, "platformio.ini"))
      )
      .toFuture

  private def findProjectDirs(): Future[Seq[String]] =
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
}
