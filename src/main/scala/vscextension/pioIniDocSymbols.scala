package vscextension

import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod
import typings.vscode.mod as vscode
// import com.
import facade.vscodeUtils.*

object PioIniSectionParser {

  /** Represents a section in platformio.ini file.
    *
    * @param name
    *   the name of the section
    * @param startLine
    *   the line number where the section starts
    * @param endLineExclusive
    *   the line number where the section ends (exclusive)
    */
  final case class PioIniSection(
      name: String,
      startLine: Int,
      endLineEx: Int
  )
  private val SectionHeader = """^\[([^\[\]]+)\]$""".r

  def parse(text: String): Seq[PioIniSection] = {
    val lines = text.split("\n", -1).toIndexedSeq
    val headers = lines.zipWithIndex.flatMap { case (line, lineNumber) =>
      line.trim match {
        case SectionHeader(rawName) =>
          val name = rawName.trim
          Option.when(isSupported(name))(name -> lineNumber)
        case _ =>
          None
      }
    }

    headers.zipWithIndex.map { case ((name, startLine), index) =>
      val endLineExclusive =
        headers.lift(index + 1).map(_._2).getOrElse(lines.length)
      PioIniSection(name, startLine, endLineExclusive)
    }
  }

  private def isSupported(name: String): Boolean =
    name == "platformio" || (name.startsWith("env:") && name.drop(4).trim.nonEmpty)

}

object pioIniDocSymbols {
  def register(context: vscode.ExtensionContext): Unit = {
    val selector = vscode.DocumentFilter().setLanguage("ini").setScheme("file")

    val provider = vscode.DocumentSymbolProvider((document, _) => {
      // only process platformio.ini files
      val isPlatformioIni =
        pathMod
          .basename(document.uri.fsPath)
          .equalsIgnoreCase("platformio.ini")

      val symbols =
        if (isPlatformioIni) {
          val lineCount = document.lineCount.toInt

          PioIniSectionParser.parse(document.getText()).map { section =>
            val startLine = section.startLine
            val endPosition =
              if (section.endLineEx < lineCount) {
                new vscode.Position(section.endLineEx, 0)
              } else {
                val lastLine = lineCount - 1
                new vscode.Position(lastLine, document.lineAt(lastLine).text.length)
              }

            val headerRange = new vscode.Range(
              startLine,
              0,
              startLine,
              document.lineAt(startLine).text.length
            )
            val range = new vscode.Range(
              new vscode.Position(startLine, 0),
              endPosition
            )
            new vscode.DocumentSymbol(
              section.name,
              "pio section",
              vscode.SymbolKind.Module,
              range,
              headerRange
            )
          }

        } else Seq()

      symbols.toJSArray
    })

    context.pushDisposable(
      vscode.languages.registerDocumentSymbolProvider(selector, provider)
    )
  }
}
