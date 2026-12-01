package vscextension

import munit.FunSuite
import vscextension.PioIniSectionParser.*

class PioIniSectionParserSuite extends FunSuite {
  test("extracts PlatformIO and environment sections with section boundaries") {
    val text = """[platformio]
default_envs = blackpill_f401ce

[env:blackpill_f401ce]
platform = ststm32

[custom]
value = ignored
"""

    val sections = PioIniSectionParser.parse(text)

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

    assertEquals(PioIniSectionParser.parse(text), Seq.empty)
  }
}
