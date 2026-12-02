package vscextension

import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod
import typings.vscode.mod as vscode
import com.ecofunctor.vsc.facade.vscodeUtils.*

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

          PioIniParser.parseToSection(document.getText()).map { section =>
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
              vscode.SymbolKind.Field,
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
