package org.simplemodeling.textus.scraper.impl

import org.simplemodeling.textus.scraper.ScraperComponent
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId}

final class ComponentFactory extends Component.BundleFactory {
  def primaryFactory: Component.PrimaryComponentFactory =
    ScraperPrimaryFactory

  override def componentletFactories: Vector[Component.ComponentletFactory] =
    Vector.empty
}

abstract class ScraperParticipantFactoryBase extends ScraperComponent.Factory {
  protected final val shared_services =
    Vector(
      ScraperComponent.ScrapingService,
      ScraperComponent.AggregateService,
      ScraperComponent.ViewService,
      ScraperComponent.EntityService
    )

  protected final def component_core(
    name: String,
    componentid: ComponentId
  ): Component.Core =
    spec_create(name, componentid, shared_services)

  override val Scraping: ScraperComponent.ScrapingServiceFactory = DefaultScrapingServiceFactory()
  override val aggregate: ScraperComponent.AggregateServiceFactory = AggregateServiceFactoryImpl()
  override val view: ScraperComponent.ViewServiceFactory = ViewServiceFactoryImpl()
  override val entity: ScraperComponent.EntityServiceFactory = DefaultEntityServiceFactory()
}

final class ScraperPrimaryComponent extends ScraperComponent

object ScraperPrimaryFactory extends ScraperParticipantFactoryBase with Component.PrimaryComponentFactory {
  override protected def create_Component(params: ComponentCreate): Component =
    new ScraperPrimaryComponent()

  override protected def create_Core(
    params: ComponentCreate,
    comp: Component
  ): Component.Core =
    component_core(ScraperComponent.name, ScraperComponent.componentId)
}

final class DefaultScrapingServiceFactory extends ScraperComponent.ScrapingServiceFactory {
  import ScraperComponent.ScrapingService.*

  override def createFetchPageActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: FetchPage
  ): FetchPageActionCall =
    FetchPageActionCall(core, action)

  override def createExtractEventsActionCall(
    core: org.goldenport.cncf.action.ActionCall.Core,
    action: ExtractEvents
  ): ExtractEventsActionCall =
    ExtractEventsActionCall(core, action)
  }

object DefaultScrapingServiceFactory {
  def apply(): DefaultScrapingServiceFactory = new DefaultScrapingServiceFactory()
  }

final class DefaultEntityServiceFactory extends ScraperComponent.EntityServiceFactory

object DefaultEntityServiceFactory {
  def apply(): DefaultEntityServiceFactory = new DefaultEntityServiceFactory()
  }

final class AggregateServiceFactoryImpl extends ScraperComponent.AggregateServiceFactory

object AggregateServiceFactoryImpl {
  def apply(): AggregateServiceFactoryImpl = new AggregateServiceFactoryImpl()
}

final class ViewServiceFactoryImpl extends ScraperComponent.ViewServiceFactory

object ViewServiceFactoryImpl {
  def apply(): ViewServiceFactoryImpl = new ViewServiceFactoryImpl()
}
