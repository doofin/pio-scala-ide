package vscextension

import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode
import com.ecofunctor.vsc.facade.vscodeUtils.*

import pioEnv.selectEnvCommandId

object statusBar {

  /** creates and initializes the status bar items. the items may be updated later
    *
    * @param context
    */
  def createStatusBarItem(context: vscode.ExtensionContext): Unit = {
    val envItem = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      100
    )
    envItem.name = "pio default environment"
    envItem.text = "pio: Loading..."
    envItem.tooltip = "change pio default environment"
    envItem.command = selectEnvCommandId
    envItem.show()

    val uploadItem = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      99
    )

    val controller = new pioEnv(envItem, uploadItem)

    context.pushDisposables(
      envItem.asInstanceOf[vscode.Disposable],
      uploadItem.asInstanceOf[vscode.Disposable],
      vscode.commands.registerCommand(selectEnvCommandId, (_: Any) =>
        controller.chooseDefaultEnvironment()
      ),
      vscode.workspace.onDidSaveTextDocument(
        document => {
          if (pathMod.basename(document.uri.fsPath).equalsIgnoreCase("platformio.ini"))
            controller.refreshStatus()
        },
        js.undefined,
        js.undefined
      )
    )

    controller.refreshStatus()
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
