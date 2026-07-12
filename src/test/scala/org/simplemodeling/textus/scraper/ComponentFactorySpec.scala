/*
 * @since   Jul. 10, 2026
 * @version Jul. 12, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper

import org.goldenport.cncf.spi.SpiOperationProvider
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.scraper.api.TextusScraperApi

final class ComponentFactorySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "ComponentFactory" should {
    "expose a primary component factory" in {
      Given("the handwritten Textus Scraper bundle factory")
      val factory = new impl.ComponentFactory()

      When("CNCF asks for its primary factory")
      val primary = factory.primaryFactory

      Then("the bundle exposes a concrete primary component factory")
      primary should not be null
    }

    "publish the generated TextusScraper component API operations" in {
      Given("the generated TextusScraper component API provider")
      val provider = TextusScraperApi.Provider

      When("CNCF asks which operations the provider exposes")
      val operations = provider
        .asInstanceOf[SpiOperationProvider]
        .spiOperations(TextusScraperApi.contract.name)
        .map(_.operation)

      Then("static fetch, dynamic render, and site navigation are part of the public component contract")
      operations should contain allOf ("FetchPage", "RenderPage", "NavigateSite", "ExtractEvents")
    }
  }
}
