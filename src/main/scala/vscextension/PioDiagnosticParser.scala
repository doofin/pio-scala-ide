package vscextension

import typings.node.pathMod
import typings.vscode.mod as vscode

private[vscextension] final class PioDiagnosticParser(
    projectDir: String,
    publish: (vscode.Uri, vscode.Diagnostic) => Unit
) {
  private val diagnosticPattern =
    """^(.+):([0-9]+):([0-9]+):\s*(fatal error|error|warning):\s*(.*)$""".r
  private val ansiPattern = "\u001b\\[[0-?]*[ -/]*[@-~]".r

  private var stdoutBuffer = ""
  private var stderrBuffer = ""

  def acceptStdout(chunk: String): Unit =
    stdoutBuffer = consume(stdoutBuffer, chunk)

  def acceptStderr(chunk: String): Unit =
    stderrBuffer = consume(stderrBuffer, chunk)

  def finish(): Unit = {
    parseLine(stdoutBuffer)
    parseLine(stderrBuffer)
    stdoutBuffer = ""
    stderrBuffer = ""
  }

  private def consume(buffer: String, chunk: String): String = {
    val lines = (buffer + chunk).split("\n", -1)
    lines.dropRight(1).foreach(parseLine)
    lines.last
  }

  private def parseLine(rawLine: String): Unit = {
    val line = ansiPattern.replaceAllIn(rawLine.stripSuffix("\r"), "")
    diagnosticPattern.findFirstMatchIn(line).foreach { matched =>
      for {
        lineNumber <- matched.group(2).toIntOption
        columnNumber <- matched.group(3).toIntOption
        if lineNumber > 0 && columnNumber > 0
      } {
        val sourcePath =
          if (pathMod.isAbsolute(matched.group(1))) matched.group(1)
          else pathMod.resolve(projectDir, matched.group(1))
        val position =
          new vscode.Position(lineNumber - 1, columnNumber - 1)
        val severity =
          if (matched.group(4) == "warning") vscode.DiagnosticSeverity.Warning
          else vscode.DiagnosticSeverity.Error
        val diagnostic = new vscode.Diagnostic(
          new vscode.Range(position, position),
          matched.group(5),
          severity
        )
        diagnostic.source = "pio-scala"
        publish(vscode.Uri.file(sourcePath), diagnostic)
      }
    }
  }
}
