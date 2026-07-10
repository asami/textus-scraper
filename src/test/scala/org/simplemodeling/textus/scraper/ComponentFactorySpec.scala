package org.simplemodeling.textus.scraper

import org.scalatest.funsuite.AnyFunSuite

class ComponentFactorySpec extends AnyFunSuite {
  test("ComponentFactory exposes a primary factory") {
    val factory = new impl.ComponentFactory()
    assert(factory.primaryFactory != null)
  }
}
