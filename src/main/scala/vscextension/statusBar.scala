package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode
import vscextension.facade.vscodeUtils.*

object statusBar {
  private val commandId = pioCommands.selectDefaultEnvironment
  private val projectConfigGlob = "**/platformio.ini"
  private val ignoredPathsGlob = "**/{.git,node_modules,.pio}/**"

  private var statusItem: Option[vscode.StatusBarItem] = None
  private var selectedProject: Option[String] = None

  def createStatusBarItem(context: vscode.ExtensionContext): Unit = {
    val item = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      100
    )
    item.name = "pioScala default environment"
    item.text = "pioScala: Loading..."
    item.tooltip = "Click to change the PlatformIO default environment"
    item.command = commandId
    item.show()
    statusItem = Some(item)

    context.pushDisposable(item.asInstanceOf[vscode.Disposable])
    context.pushDisposable(
      vscode.commands.registerCommand(commandId, (_: Any) => chooseDefaultEnvironment())
    )
    context.pushDisposable(
      vscode.workspace.onDidSaveTextDocument(
        document => {
          if (pathMod.basename(document.uri.fsPath).equalsIgnoreCase("platformio.ini"))
            refreshStatus()
        },
        js.undefined,
        js.undefined
      )
    )
    refreshStatus()
  }

  private def refreshStatus(): Unit =
    findProjectDirs().map { projectDirs =>
      val project =
        selectedProject.filter(projectDirs.contains).orElse {
          if (projectDirs.size == 1) Some(projectDirs.head) else None
        }
      selectedProject = project

      project match {
        case Some(projectDir) =>
          readConfig(projectDir)
            .map { document =>
              val defaults = PioIniParser.defaultEnvironments(document.getText())
              statusItem.foreach { item =>
                val shown = if (defaults.isEmpty) "(not set)" else defaults.mkString(", ")
                item.text = s"pioScala: $shown"
                item.tooltip =
                  s"Default environment for ${pathMod.basename(projectDir)}. Click to change."
              }
            }
            .failed
            .foreach { error =>
              vscode.window.showErrorMessage(
                s"pioScala: Could not read platformio.ini: $error"
              )
            }
        case None =>
          statusItem.foreach { item =>
            item.text =
              if (projectDirs.isEmpty) "pioScala: No project"
              else "pioScala: Select project"
          }
      }
    }.failed.foreach { error =>
      vscode.window.showErrorMessage(
        s"pioScala: Could not find PlatformIO projects: $error"
      )
    }

  private def chooseDefaultEnvironment(): Unit =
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
      if (environments.isEmpty) {
        vscode.window.showErrorMessage(
          s"pioScala: No [env:...] sections found in ${pathMod.join(projectDir, "platformio.ini")}."
        )
        Future.successful(())
      } else {
        vscode.window
          .showQuickPick(
            js.Array(environments*),
            vscode
              .QuickPickOptions()
              .setTitle("Select default PlatformIO environment")
              .setPlaceHolder("This updates default_envs in platformio.ini")
          )
          .toFuture
          .flatMap {
            case selected: String => updateDefaultEnvironment(document, selected, projectDir)
            case _                => Future.successful(())
          }
      }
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
        Future.failed(new IllegalStateException("VS Code rejected the platformio.ini edit"))
      else {
        document.save().toFuture.flatMap { saved =>
          if (!saved)
            Future.failed(new IllegalStateException("Could not save platformio.ini"))
          else {
            selectedProject = Some(projectDir)
            statusItem.foreach { item =>
              item.text = s"pioScala: $environment"
              item.tooltip =
                s"Default environment for ${pathMod.basename(projectDir)}. Click to change."
            }
            Future.successful(())
          }
        }
      }
    }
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
