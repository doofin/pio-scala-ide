package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode
import com.ecofunctor.vsc.facade.vscodeUtils.*

import pioEnvironment.*

object statusBar {
  def createStatusBarItem(context: vscode.ExtensionContext): Unit = {
    val item = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      100
    )
    item.name = "pioScala default environment"
    item.text = "pioScala: Loading..."
    item.tooltip = "change the pio default environment"
    item.command = commandId
    item.show()
    currMainStatusItem = Some(item)

    context.pushDisposable(item.asInstanceOf[vscode.Disposable])

    val uploadMonitorItem = vscode.window.createStatusBarItem(
      vscode.StatusBarAlignment.Right,
      99
    )
    uploadMonitorItem.name = "upload & monitor"
    uploadMonitorItem.hide()
    currUploadMStatusItem = Some(uploadMonitorItem)
    context.pushDisposable(uploadMonitorItem.asInstanceOf[vscode.Disposable])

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
}
