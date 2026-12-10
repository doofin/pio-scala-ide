package vscextension

import scala.scalajs.js.JSConverters.*

import typings.vscode.mod as vscode

object pioTaskExecution {
  def pio(args: Seq[String], cwd: String): vscode.ProcessExecution =
    new vscode.ProcessExecution(
      "pio",
      args.toJSArray,
      vscode.ProcessExecutionOptions().setCwd(cwd)
    )
}
