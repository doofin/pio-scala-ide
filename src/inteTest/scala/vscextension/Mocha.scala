package vscextension

import scala.scalajs.js
import scala.scalajs.js.Thenable
import scala.scalajs.js.annotation.JSImport

/** Lightweight Scala.js helpers for Mocha tests and Node's strict assertions. */
object Mocha {
  @js.native
  @JSImport("node:assert/strict", JSImport.Namespace)
  private object strictAssert extends js.Object {
    def ok(value: Boolean, message: String): Unit = js.native
    def deepStrictEqual(actual: js.Any, expected: js.Any, message: String): Unit = js.native
    def notDeepStrictEqual(actual: js.Any, expected: js.Any, message: String): Unit = js.native
    def fail(message: String): Nothing = js.native
  }

  /** Defines a test suite with the given name and body.
    *
    * @param name
    * @param body
    */
  def suite(name: String)(body: () => Unit): Unit =
    js.Dynamic.global.suite(name, body)

  /** run a single test. should be used within a suite.
    *
    * @param name
    * @param body
    */
  def test(name: String)(body: () => Thenable[Unit]): Unit =
    js.Dynamic.global.test(name, body)

  def assert(condition: Boolean, message: String = "Assertion failed"): Unit =
    strictAssert.ok(condition, message)

  def assertEquals[A](actual: A, expected: A, message: String = ""): Unit =
    strictAssert.deepStrictEqual(
      actual.asInstanceOf[js.Any],
      expected.asInstanceOf[js.Any],
      message
    )

  def assertNotEquals[A](actual: A, expected: A, message: String = ""): Unit =
    strictAssert.notDeepStrictEqual(
      actual.asInstanceOf[js.Any],
      expected.asInstanceOf[js.Any],
      message
    )

  def fail(message: String): Nothing =
    strictAssert.fail(message)
}
