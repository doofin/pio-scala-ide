package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.scalajs.js.Thenable.Implicits.*

import typings.node.pathMod
import typings.vscode.mod as vscode
import com.ecofunctor.vsc.facade.vscodeUtils.*

import pioCommands.monitorComm
import pioEnv.selectEnvCommandId

object statusBar {

  /** creates and initializes the status bar items. the items may be updated later
    *
    * @param context
    */
  def createStatusBarItem(context: vscode.ExtensionContext): Unit = {
    val envItem = mkMainItem()
    val uploadItem = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      99
    )

    val monitorCommand =
      vscode.commands.registerCommand(monitorComm, (_: Any) => startMonitor())

    val monitorItem = mkItem(
      "monitor",
      "$(remote-explorer)",
      "pio device monitor",
      vscode.Command(title = "pio monitor", command = monitorComm),
      98
    )

    val items = Seq(envItem, uploadItem, monitorItem)

    val env = new pioEnv(envItem, uploadItem)

    context.pushDisposables(items.map(_.asInstanceOf[vscode.Disposable]): _*)

    context.pushDisposables(
      vscode.commands
        .registerCommand(selectEnvCommandId, { _ => env.setDefaultEnv() }),
      monitorCommand,
      vscode.workspace.onDidSaveTextDocument(
        { doc =>
          if (pathMod.basename(doc.uri.fsPath).equalsIgnoreCase("platformio.ini"))
            env.refreshStatus()
        },
        js.undefined,
        js.undefined
      )
    )

    env.refreshStatus()
  }

  private def startMonitor(): Unit =
    pioEnv
      .findProjectDirs()
      .flatMap(pioEnv.selectProject)
      .flatMap {
        case Some(projectDir) =>
          vscode.tasks
            .executeTask(pioTasks.taskDeviceMonitor(projectDir))
            .toFuture
            .map(_ => ())
        case None => Future.successful(())
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(s"pioScala: Could not start device monitor: $error")
      }

  def mkMainItem() = {
    val envItem = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      100
    )
    envItem.name = "pio default environment"
    envItem.text = "pio: Loading..."
    envItem.tooltip = "change pio default environment"
    envItem.command = selectEnvCommandId
    envItem.show()
    envItem
  }

  def mkItem(
      name: String,
      txtOrIcon: String,
      tooltip: String,
      command: String | vscode.Command,
      priority: Double
  ) = {
    val item =
      vscode.window.createStatusBarItem(
        vscode.StatusBarAlignment.Right,
        priority
      )
    item.name = name
    item.text = txtOrIcon
    item.tooltip = tooltip
    item.command = command
    item.show()
    item
  }

  def updUploadItem(
      uploadItem: vscode.StatusBarItem,
      projectDir: String,
      environment: String
  ): Unit = {
    uploadItem.name = "upload & monitor"
    uploadItem.text = "$(arrow-down)"
    uploadItem.tooltip = s"Upload & monitor <$environment>"
    uploadItem.command = vscode
      .Command(
        title = s"Upload & Monitor ($environment)",
        command = pioCommands.uploadAndMonitor
      )
      .setArguments(js.Array(pio.UploadAndMonitorReq(projectDir, environment)))
    uploadItem.show()
  }
}
