package vscextension

import scala.scalajs.js
import typings.vscode.mod as vscode

import IntegrationTestMain.extension

import Mocha.*

/** The main entry for integration test, via Mocha framework. Munit tests are also supported but
  * require additional setup
  */
object pioBuildTest {
  def test1(): Unit = {
    suite("pio commands integration suite") { () =>
      test("pio build command exists") { () =>
        extension.get
          .activate()
          .`then`((_: js.Any) =>
            vscode.commands
              .getCommands()
              .`then`((commands: js.Array[String]) => {
                Mocha.assert(
                  commands.contains("pio-scala.buildProject"),
                  "pio-scala.buildProject is not registered"
                )
                Mocha.assert(
                  commands.contains("pio-scala.selectDefaultEnvironment"),
                  "pio-scala.selectDefaultEnvironment is not registered"
                )
                Mocha.assert(
                  commands.contains(pioCommands.uploadAndMonitorDefault),
                  s"${pioCommands.uploadAndMonitorDefault} is not registered"
                )
                Mocha.assert(
                  commands.contains(pioCommands.importClangdCompilationDatabase),
                  s"${pioCommands.importClangdCompilationDatabase} is not registered"
                )
              })
          )
          .asInstanceOf[js.Thenable[Unit]]
      }
    }

  }

}
