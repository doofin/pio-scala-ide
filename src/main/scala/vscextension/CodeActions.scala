package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*
import com.ecofunctor.vsc.CodeActions.vscCodeActionProvider

object CodeActions {
  private val actionTitle = "create doc string"

  def registerCodeActions(context: vscode.ExtensionContext): Unit = {
    val provider =
      new js.Object {
        def provideCodeActions(
            document: vscode.TextDocument,
            range: vscode.Selection,
            _codeActionContext: vscode.CodeActionContext,
            _token: vscode.CancellationToken
        ): js.Promise[js.Array[vscode.CodeAction]] = {

          vscode.commands
            .executeCommand[js.Array[vscode.DocumentSymbol]](
              "vscode.executeDocumentSymbolProvider",
              document.uri
            )
            .toFuture
            .map { symbols =>
              val func = functionAt(symbols, range.start)

              // skip if the function already has a doc comment above
              func.filterNot { symbol =>
                hasDocAbove(document, declarationLine(symbol))
              } match {
                case Some(symbol) => js.Array(createDocAction(document, symbol))
                case None         => js.Array()
              }
            }
            .toJSPromise
        }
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
      symbols: js.Array[vscode.DocumentSymbol],
      position: vscode.Position
  ) =
    flattenSymbols(symbols)
      .filter { symbol =>
        val kind = symbol.kind.asInstanceOf[Double].toInt
        val functionKinds =
          Seq(
            vscode.SymbolKind.Function,
            vscode.SymbolKind.Method,
            vscode.SymbolKind.Constructor
          )
        val symbolRange = rangeOf(symbol)
        val startLine =
          symbolRange.start.line.toInt
        val endLine =
          symbolRange.end.line.toInt
        functionKinds.contains(kind) &&
        position.line.toInt >= startLine &&
        position.line.toInt <= endLine
      }
      .sortBy { symbol =>
        val symbolRange = rangeOf(symbol)
        val startLine =
          symbolRange.start.line.toInt
        val endLine =
          symbolRange.end.line.toInt
        endLine - startLine
      }
      .headOption

  private def flattenSymbols(symbols: js.Array[vscode.DocumentSymbol]): Seq[vscode.DocumentSymbol] =
    symbols.iterator.toSeq.flatMap { symbol =>
      val children = symbol.children
      val nested =
        if (js.Dynamic.global.Array.isArray(children).asInstanceOf[Boolean])
          flattenSymbols(children)
        else Seq.empty
      symbol +: nested
    }

  private def rangeOf(symbol: vscode.DocumentSymbol) = symbol.range

  private def declarationLine(symbol: vscode.DocumentSymbol): Int = {
    val selectionRange = symbol.selectionRange
    val line =
      if (js.typeOf(selectionRange) != "undefined")
        selectionRange.start.line
      else rangeOf(symbol).start.line
    line.toInt
  }

  private def hasDocAbove(document: vscode.TextDocument, line: Int): Boolean =
    (line - 1 to 0 by -1).iterator
      .map(index => document.lineAt(index).text.trim)
      .find(_.nonEmpty)
      .exists(text => text.startsWith("///") || text.endsWith("*/"))

  private def createDocAction(
      document: vscode.TextDocument,
      symbol: vscode.DocumentSymbol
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
