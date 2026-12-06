package vscextension

import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.vscode.mod as vscode
import vscextension.io.process as nodeProcess

object pioTaskExecution {
  def pio(args: Seq[String], cwd: String): vscode.CustomExecution =
    create("pio", args, cwd, cwd)

  def create(
      command: String,
      args: Seq[String],
      cwd: String,
      projectDir: String
  ): vscode.CustomExecution =
    new vscode.CustomExecution(_ =>
      js.Promise.resolve(
        new PioTaskPseudoterminal(command, args, cwd, projectDir).terminal
      ).asInstanceOf[typings.std.PromiseLike[vscode.Pseudoterminal]]
    )
}

private final class PioTaskPseudoterminal(
    command: String,
    args: Seq[String],
    cwd: String,
    projectDir: String
) {
  private val output = new vscode.EventEmitter[String]()
  private val closeEvent = new vscode.EventEmitter[Int]()
  private var child: Option[nodeProcess.ChildProcess] = None
  private var parser: Option[PioDiagnosticParser] = None
  private var started = false
  private var completed = false

  val terminal: vscode.Pseudoterminal =
    js.Dynamic
      .literal(
        onDidWrite = output.asInstanceOf[js.Dynamic].selectDynamic("event"),
        onDidClose = closeEvent.asInstanceOf[js.Dynamic].selectDynamic("event"),
        open = (_: js.UndefOr[vscode.TerminalDimensions]) => start(),
        close = () => stop(),
        handleInput = (data: String) =>
          if (!completed) child.foreach(_.stdin.write(data))
      )
      .asInstanceOf[vscode.Pseudoterminal]

  private def start(): Unit =
    if (!started) {
      started = true
      parser = Some(pioDiagnostics.startRun(projectDir))
      val process = nodeProcess.spawn(command, args.toJSArray, cwd)
      child = Some(process)
      process.stdout.setEncoding("utf8").on("data", chunk => writeStdout(chunk.asInstanceOf[String]))
      process.stderr.setEncoding("utf8").on("data", chunk => writeStderr(chunk.asInstanceOf[String]))
      process.on("error", error => {
        writeTerminal(s"Failed to start $command: $error\r\n")
        complete(1)
      })
      process.on("close", (code, _) => complete(exitCode(code)))
    }

  private def writeStdout(text: String): Unit = {
    parser.foreach(_.acceptStdout(text))
    writeTerminal(text)
  }

  private def writeStderr(text: String): Unit = {
    parser.foreach(_.acceptStderr(text))
    writeTerminal(text)
  }

  private def writeTerminal(text: String): Unit =
    output.fire(text.replace("\r\n", "\n").replace("\n", "\r\n"))

  private def stop(): Unit =
    if (!completed) {
      child.foreach(_.kill())
      complete(1)
    }

  private def complete(exitCode: Int): Unit =
    if (!completed) {
      completed = true
      parser.foreach(_.finish())
      parser = None
      closeEvent.fire(exitCode)
      output.dispose()
      closeEvent.dispose()
    }

  private def exitCode(value: js.Any): Int =
    if (js.typeOf(value) == "number") value.asInstanceOf[Double].toInt
    else 1
}
