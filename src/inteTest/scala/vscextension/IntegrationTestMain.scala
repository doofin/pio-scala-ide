package vscextension

import munit.FunSuite

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import typings.vscode.mod as vscode

import Mocha.*

/** Entry point for Mocha tests and MUnit suites running in the VS Code host. */
object IntegrationTestMain {
  val extension =
    vscode.extensions.getExtension[js.Any]("doofin.pio-scala-ide")
  def main(args: Array[String]): Unit = {
    pioBuildTest.test1()
    PioDiagnosticsTest.register()

    // Register MUnit suites through the Mocha bridge.
    val munitSuites =
      Seq(
        new codeLensTest,
        new StatusBarTest,
        new PioTaskProgressTest
      )
    munitSuites.foreach(execMunitTests)
  }

  /** Executes the given Munit test suite within a Mocha suite.
    *
    * @param munitSuite
    */
  def execMunitTests(munitSuite: FunSuite): Unit = {
    suite("Munit extension integration") { () =>
      munitSuite.munitTests().foreach { t =>
        test(t.name) { () =>
          t.body().map(_ => ()).toJSPromise
        }
      }
    }
  }

}
