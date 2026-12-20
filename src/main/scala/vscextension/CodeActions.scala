package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*

object CodeActions {
  private val actionTitle = "Generate C++ docstring"

  def registerCodeActions(context: vscode.ExtensionContext): Unit = {
    val provider =
      new js.Object {
        def provideCodeActions(
            document: vscode.TextDocument,
            range: vscode.Selection,
            _codeActionContext: vscode.CodeActionContext,
            _token: vscode.CancellationToken
        ): js.Promise[js.Array[vscode.CodeAction]] =
          vscode.commands
            .executeCommand[js.Array[js.Dynamic]](
              "vscode.executeDocumentSymbolProvider",
              document.uri
            )
            .toFuture
            .map { symbols =>
              if (!js.Dynamic.global.Array.isArray(symbols).asInstanceOf[Boolean])
                js.Array()
              else
                functionAt(symbols, range.start).filterNot { symbol =>
                  hasDocCommentAbove(document, declarationLine(symbol))
                } match {
                  case Some(symbol) => js.Array(createDocstringAction(document, symbol))
                  case None         => js.Array()
                }
            }
            .toJSPromise
      }.asInstanceOf[vscode.CodeActionProvider[vscode.CodeAction]]

    val registration = vscode.languages.registerCodeActionsProvider(
      selector = "cpp",
      provider = provider,
      metadata = vscode
        .CodeActionProviderMetadata()
        .setProvidedCodeActionKinds(js.Array(vscode.CodeActionKind.Refactor))
    )
    context.pushDisposable(registration)
  }

  private def functionAt(
      symbols: js.Array[js.Dynamic],
      position: vscode.Position
  ): Option[js.Dynamic] =
    flattenSymbols(symbols)
      .filter { symbol =>
        val kind = symbol.selectDynamic("kind").asInstanceOf[Double].toInt
        val functionKinds =
          Seq(
            vscode.SymbolKind.Function,
            vscode.SymbolKind.Method,
            vscode.SymbolKind.Constructor
          )
        val symbolRange = rangeOf(symbol)
        val startLine =
          symbolRange.selectDynamic("start").selectDynamic("line").asInstanceOf[Double].toInt
        val endLine =
          symbolRange.selectDynamic("end").selectDynamic("line").asInstanceOf[Double].toInt
        functionKinds.contains(kind) &&
        position.line.toInt >= startLine &&
        position.line.toInt <= endLine
      }
      .sortBy { symbol =>
        val symbolRange = rangeOf(symbol)
        val startLine =
          symbolRange.selectDynamic("start").selectDynamic("line").asInstanceOf[Double].toInt
        val endLine =
          symbolRange.selectDynamic("end").selectDynamic("line").asInstanceOf[Double].toInt
        endLine - startLine
      }
      .headOption

  private def flattenSymbols(symbols: js.Array[js.Dynamic]): Seq[js.Dynamic] =
    symbols.iterator.toSeq.flatMap { symbol =>
      val children = symbol.selectDynamic("children")
      val nested =
        if (js.Dynamic.global.Array.isArray(children).asInstanceOf[Boolean])
          flattenSymbols(children.asInstanceOf[js.Array[js.Dynamic]])
        else Seq.empty
      symbol +: nested
    }

  private def rangeOf(symbol: js.Dynamic): js.Dynamic = {
    val range = symbol.selectDynamic("range")
    if (js.typeOf(range) != "undefined") range
    else symbol.selectDynamic("location").selectDynamic("range")
  }

  private def declarationLine(symbol: js.Dynamic): Int = {
    val selectionRange = symbol.selectDynamic("selectionRange")
    val line =
      if (js.typeOf(selectionRange) != "undefined")
        selectionRange.selectDynamic("start").selectDynamic("line")
      else rangeOf(symbol).selectDynamic("start").selectDynamic("line")
    line.asInstanceOf[Double].toInt
  }

  private def hasDocCommentAbove(document: vscode.TextDocument, line: Int): Boolean =
    (line - 1 to 0 by -1).iterator
      .map(index => document.lineAt(index).text.trim)
      .find(_.nonEmpty)
      .exists(text => text.startsWith("///") || text.endsWith("*/"))

  private def createDocstringAction(
      document: vscode.TextDocument,
      symbol: js.Dynamic
  ): vscode.CodeAction = {
    val line = declarationLine(symbol)
    val lineText = document.lineAt(line).text
    val indentation = lineText.takeWhile(character => character == ' ' || character == '\t')
    val newline = if (document.getText().contains("\r\n")) "\r\n" else "\n"
    val docstring = s"$indentation/**$newline$indentation * $newline$indentation */$newline"
    val edit = new vscode.WorkspaceEdit()
    edit.insert(document.uri, new vscode.Position(line, 0), docstring)

    val action = new vscode.CodeAction(
      actionTitle,
      vscode.CodeActionKind.Refactor
    )
    action.edit = edit
    action
  }
}
