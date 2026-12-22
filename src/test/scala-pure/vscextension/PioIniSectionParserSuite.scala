package vscextension

import munit.FunSuite
import PioIniParser.*

class PioIniSectionParserSuite extends FunSuite {
  test("extracts PlatformIO and environment sections with section boundaries") {
    val text = """[platformio]
default_envs = blackpill_f401ce

[env:blackpill_f401ce]
platform = ststm32

[custom]
value = ignored
"""

    val sections = PioIniParser.parseToSection(text)

    assertEquals(
      sections,
      Seq(
        PioIniSection("platformio", startLine = 0, endLineEx = 3),
        PioIniSection("env:blackpill_f401ce", startLine = 3, endLineEx = 6)
      )
    )
  }

  test("ignores malformed, empty, and unsupported section headers") {
    val text = """[]
[env:]
[unfinished
[other]
key = value
"""

    assertEquals(PioIniParser.parseToSection(text), Seq.empty)
  }

  test("reads and updates default environments in the platformio section") {
    val text = """[platformio]
default_envs = first, second ; keep comment

[env:first]
platform = ststm32

[env:second]
platform = ststm32
"""

    assertEquals(PioIniParser.environments(text), Seq("first", "second"))
    assertEquals(PioIniParser.defaultEnvironments(text), Seq("first", "second"))

    val updated = PioIniParser.setDefaultEnvironment(text, "second")

    assert(updated.contains("default_envs = second ; keep comment"))
    assertEquals(PioIniParser.defaultEnvironments(updated), Seq("second"))
  }

  test("adds the platformio section and default when missing") {
    val updated = PioIniParser.setDefaultEnvironment("[env:board]\n", "board")

    assert(updated.contains("[platformio]\ndefault_envs = board"))
    assertEquals(PioIniParser.defaultEnvironments(updated), Seq("board"))
  }

  test("resolves default and inherited environment references at the cursor") {
    val text = """[platformio]
default_envs = first, second ; comment

[env:first]
platform = ststm32

[env:second]
extends = first
"""

    assertEquals(
      PioIniParser.environmentDefinitionAt(text, lineNumber = 1, column = 22),
      Some(PioIniSection("env:second", startLine = 6, endLineEx = 8))
    )
    assertEquals(
      PioIniParser.environmentDefinitionAt(text, lineNumber = 7, column = 11),
      Some(PioIniSection("env:first", startLine = 3, endLineEx = 5))
    )
  }

  test("does not resolve non-reference values or unknown environments") {
    val text = """[platformio]
default_envs = missing

[env:board]
board = missing
"""

    assertEquals(PioIniParser.environmentDefinitionAt(text, 1, 16), None)
    assertEquals(PioIniParser.environmentDefinitionAt(text, 4, 9), None)
  }
}
