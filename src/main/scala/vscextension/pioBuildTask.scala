package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

object pioBuildTask {
  private val problemMatcher = "$pio-scala-gcc"

  def create(projectDir: String): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala.buildProject"),
      scope = vscode.TaskScope.Workspace,
      name = s"Build PlatformIO Project: ${pathMod.basename(projectDir)}",
      source = "pio-scala",
      execution = pio.runPio(Seq("run"), projectDir),
      problemMatchers = js.Array(problemMatcher)
    )

  def run(projectDir: String): Unit = {
    val task = create(projectDir)
    vscode.tasks.executeTask(task).toFuture.failed.foreach { error =>
      vscode.window.showErrorMessage(s"${task.name}: $error")
    }
  }
}
