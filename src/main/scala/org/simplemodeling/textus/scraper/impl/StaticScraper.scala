/*
 * @since   Jul. 10, 2026
 * @version Jul. 13, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.scraper.impl

import java.net.URI
import java.util.Locale
import scala.jdk.CollectionConverters.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.action.ActionCallFeaturePart
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.http.HttpResponse
import org.goldenport.protocol.Property
import org.jsoup.Jsoup

sealed trait ScrapeErrorKind {
  def name: String
}

object ScrapeErrorKind {
  case object UnsupportedFetch extends ScrapeErrorKind {
    val name = "unsupported_fetch"
  }

  case object NetworkError extends ScrapeErrorKind {
    val name = "network_error"
  }

  case object SourceError extends ScrapeErrorKind {
    val name = "source_error"
  }

  case object ParseError extends ScrapeErrorKind {
    val name = "parse_error"
  }
}

trait StaticSourceLoader {
  def load(
    core: ActionCall.Core,
    url: String
  ): StaticSourceLoader.Result
}

object StaticSourceLoader {
  sealed trait Result

  final case class Loaded(
    url: String,
    status: Int,
    body: String
  ) extends Result

  final case class Failed(
    kind: ScrapeErrorKind,
    message: String
  ) extends Result

  final case class Options(
    acceptLanguage: String = "ja,en;q=0.8",
    timeoutSeconds: Int = 10,
    userAgent: String = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36",
    fixtureConfigKey: String => Option[String] = _ => None
  )

  def dsl(options: Options = Options()): StaticSourceLoader =
    new StaticSourceLoader {
      def load(
        core: ActionCall.Core,
        url: String
      ): Result = {
        val headers = Map(
          "Accept" -> "text/html,application/xhtml+xml",
          "Accept-Language" -> options.acceptLanguage,
          "User-Agent" -> options.userAgent
        )
        val properties = Vector(Property("http.timeout-seconds", options.timeoutSeconds.toString, None))
        _request_url(core, url) match {
          case Right(requesturl) =>
            core.executionContext.runtime.unitOfWorkInterpreter(UnitOfWorkOp.HttpGet(requesturl, headers, properties)) match {
              case Consequence.Success(response) => _response(url, response)
              case Consequence.Failure(conclusion) =>
                Failed(ScrapeErrorKind.NetworkError, conclusion.display)
            }
          case Left(failure) => failure
        }
      }

      private def _request_url(
        core: ActionCall.Core,
        url: String
      ): Either[Failed, String] =
        options.fixtureConfigKey(url).flatMap(key => _config_string(core, key).map(_ -> key)) match {
          case Some((baseurl, key)) =>
            _fixture_url(baseurl, url).toRight(Failed(ScrapeErrorKind.SourceError, s"$key is invalid: $baseurl"))
          case None => Right(url)
        }

      private def _config_string(
        core: ActionCall.Core,
        key: String
      ): Option[String] =
        LoaderConfig(core).string(key)

      private def _fixture_url(
        baseurl: String,
        originalurl: String
      ): Option[String] =
        try {
          val baseuri = URI.create(baseurl)
          val originaluri = URI.create(originalurl)
          val path = Option(originaluri.getRawPath).filter(_.nonEmpty).getOrElse("/")
          val relativepath = path.stripPrefix("/")
          val query = Option(originaluri.getRawQuery).map(x => s"?$x").getOrElse("")
          Some(baseuri.resolve(s"$relativepath$query").toString)
        } catch {
          case _: IllegalArgumentException => None
        }

      private def _response(
        url: String,
        response: HttpResponse
      ): Result =
        if (response.code / 100 != 2)
          Failed(ScrapeErrorKind.SourceError, s"HTTP ${response.code} while fetching $url")
        else
          response.getString
            .map(body => Loaded(url, response.code, body))
            .getOrElse(Failed(ScrapeErrorKind.SourceError, s"HTTP response body is not text: $url"))
    }

  def fixed(routes: Map[String, String]): StaticSourceLoader =
    new StaticSourceLoader {
      def load(
        core: ActionCall.Core,
        url: String
      ): Result =
        routes.get(url)
          .map(Loaded(url, 200, _))
          .getOrElse(Failed(ScrapeErrorKind.SourceError, s"fixture page not found: $url"))
    }

  def fixed(body: String): StaticSourceLoader =
    new StaticSourceLoader {
      def load(
        core: ActionCall.Core,
        url: String
      ): Result =
        Loaded(url, 200, body)
    }

  def failed(kind: ScrapeErrorKind, message: String): StaticSourceLoader =
    new StaticSourceLoader {
      def load(
        core: ActionCall.Core,
        url: String
      ): Result =
        Failed(kind, message)
    }

  private final case class LoaderConfig(
    core: ActionCall.Core
  ) extends ActionCall.Core.Holder with ActionCallFeaturePart {
    def string(key: String): Option[String] =
      config_string(key)
  }
}

final case class ScrapedLink(
  url: String,
  label: Option[String],
  score: Int
)

final case class ScrapedHtmlPage(
  url: String,
  status: Int,
  title: Option[String],
  text: String,
  body: String,
  links: Vector[ScrapedLink]
)

final case class SourceNavigationOptions(
  maxPages: Int = 8,
  maxTextChars: Int = 4000,
  keywords: Vector[String] = StaticSiteNavigator.defaultKeywords
)

final case class SourceNavigationFailure(
  kind: ScrapeErrorKind,
  message: String
)

final case class SourceContextPage(
  url: String,
  title: Option[String],
  text: String
)

final case class SourceNavigationResult(
  pages: Vector[SourceContextPage],
  failures: Vector[SourceNavigationFailure]
)

object HtmlPageExtractor {
  def extract(
    url: String,
    status: Int,
    body: String,
    options: SourceNavigationOptions = SourceNavigationOptions()
  ): Option[ScrapedHtmlPage] = {
    val document = Jsoup.parse(body, url)
    val text = compactText(Option(document.body()).map(_.text()).getOrElse(""), options.maxTextChars)
    Option(text).filter(_.nonEmpty).map { value =>
      ScrapedHtmlPage(
        url,
        status,
        Option(document.title()).map(_.trim).filter(_.nonEmpty),
        value,
        body,
        StaticSiteNavigator.candidateLinks(URI.create(url), body, options)
      )
    }
  }

  def compactText(
    value: String,
    maxChars: Int
  ): String =
    Option(value).getOrElse("")
      .replace(' ', ' ')
      .replaceAll("\\s+", " ")
      .trim
      .take(maxChars)
}

object StaticSiteNavigator {
  val defaultKeywords: Vector[String] = Vector(
    "exhibition",
    "exhibitions",
    "event",
    "events",
    "schedule",
    "program",
    "collection",
    "special",
    "current",
    "upcoming",
    "展覧会",
    "展示",
    "企画展",
    "特別展",
    "開催中",
    "開催予定",
    "イベント",
    "スケジュール"
  )

  def loadContext(
    core: ActionCall.Core,
    seedUrls: Vector[String],
    loader: StaticSourceLoader,
    options: SourceNavigationOptions = SourceNavigationOptions()
  ): SourceNavigationResult =
    load_context(seedUrls, url => loader.load(core, url), options)

  private[scraper] def load_context(
    seedurls: Vector[String],
    load: String => StaticSourceLoader.Result,
    options: SourceNavigationOptions = SourceNavigationOptions()
  ): SourceNavigationResult = {
    val seeds = seedurls.flatMap(publicUri).distinctBy(normalizedUrl)
    val seedresults =
      _load_pages(seeds, load, options, Vector.empty, Vector.empty, Set.empty)
    val candidates = seedresults.pages
      .flatMap(page => candidateLinks(URI.create(page.url), page.body, options).map(link => URI.create(link.url)))
      .distinctBy(normalizedUrl)
      .filterNot(uri => seedresults.visited.contains(normalizedUrl(uri)))
      .sortBy(uri => (-linkScore(uri.toString, options), uri.toString))
      .take(options.maxPages - seedresults.pages.size)
    val allresults = _load_pages(
      candidates,
      load,
      options,
      seedresults.pages,
      seedresults.failures,
      seedresults.visited
    )
    SourceNavigationResult(
      allresults.pages.map(page => SourceContextPage(page.url, page.title, page.text)),
      allresults.failures
    )
  }

  def candidateLinks(
    pageuri: URI,
    body: String,
    options: SourceNavigationOptions = SourceNavigationOptions()
  ): Vector[ScrapedLink] = {
    val document = Jsoup.parse(body, pageuri.toString)
    document.select("a[href]").asScala.toVector.flatMap { element =>
      val href = element.attr("href")
      val label = s"${element.text()} $href"
      _absolute_uri(pageuri, href).filter { uri =>
        isSameOrigin(pageuri, uri) &&
          isNavigableHtmlUri(uri) &&
          linkScore(label, options) > 0
      }.map { uri =>
        ScrapedLink(uri.toString, Option(cleanText(element.text())).filter(_.nonEmpty), linkScore(label, options))
      }
    }.distinctBy(_.url)
  }

  def publicUri(value: String): Option[URI] =
    try {
      val uri = URI.create(value)
      val scheme = Option(uri.getScheme).map(_.toLowerCase(Locale.ROOT)).getOrElse("")
      val host = Option(uri.getHost).map(_.toLowerCase(Locale.ROOT)).getOrElse("")
      if ((scheme == "http" || scheme == "https") && host.nonEmpty)
        Some(uri)
      else
        None
    } catch {
      case _: IllegalArgumentException => None
    }

  def normalizedUrl(uri: URI): String =
    uri.normalize().toString.replaceAll("#.*$", "").replaceAll("/$", "")

  def isSameOrigin(
    lhs: URI,
    rhs: URI
  ): Boolean =
    Option(lhs.getScheme).map(_.toLowerCase(Locale.ROOT)) == Option(rhs.getScheme).map(_.toLowerCase(Locale.ROOT)) &&
      Option(lhs.getHost).map(_.toLowerCase(Locale.ROOT)) == Option(rhs.getHost).map(_.toLowerCase(Locale.ROOT)) &&
      _port(lhs) == _port(rhs)

  def isNavigableHtmlUri(uri: URI): Boolean = {
    val path = Option(uri.getPath).getOrElse("").toLowerCase(Locale.ROOT)
    !Vector(
      ".css", ".js", ".json", ".xml", ".pdf", ".zip",
      ".jpg", ".jpeg", ".png", ".gif", ".svg", ".webp", ".ico",
      ".mp3", ".mp4", ".mov", ".avi"
    ).exists(path.endsWith)
  }

  def linkScore(
    value: String,
    options: SourceNavigationOptions = SourceNavigationOptions()
  ): Int = {
    val normalized = value.toLowerCase(Locale.ROOT)
    options.keywords.count(keyword => normalized.contains(keyword.toLowerCase(Locale.ROOT)))
  }

  def cleanText(value: String): String =
    Option(value).getOrElse("")
      .map {
        case c if c >= '０' && c <= '９' => ('0' + (c - '０')).toChar
        case '　' => ' '
        case '．' => '.'
        case '／' => '/'
        case c => c
      }.mkString
      .replace(' ', ' ')
      .replaceAll("\\s+", " ")
      .trim

  private final case class LoadState(
    pages: Vector[ScrapedHtmlPage],
    failures: Vector[SourceNavigationFailure],
    visited: Set[String]
  )

  private def _load_pages(
    uris: Vector[URI],
    load: String => StaticSourceLoader.Result,
    options: SourceNavigationOptions,
    pages: Vector[ScrapedHtmlPage],
    failures: Vector[SourceNavigationFailure],
    visited: Set[String]
  ): LoadState =
    uris.foldLeft(LoadState(pages, failures, visited)) { (state, uri) =>
      if (state.pages.size >= options.maxPages || state.visited.contains(normalizedUrl(uri)))
        state
      else {
        val nextvisited = state.visited + normalizedUrl(uri)
        load(uri.toString) match {
          case StaticSourceLoader.Loaded(url, status, body) if status >= 200 && status < 300 =>
            HtmlPageExtractor.extract(url, status, body, options) match {
              case Some(page) => state.copy(pages = state.pages :+ page, visited = nextvisited)
              case None =>
                state.copy(
                  failures = state.failures :+ SourceNavigationFailure(ScrapeErrorKind.ParseError, s"source page has no usable visible text: $url"),
                  visited = nextvisited
                )
            }
          case StaticSourceLoader.Loaded(url, status, _) =>
            state.copy(
              failures = state.failures :+ SourceNavigationFailure(ScrapeErrorKind.SourceError, s"source page returned HTTP $status: $url"),
              visited = nextvisited
            )
          case StaticSourceLoader.Failed(kind, message) =>
            state.copy(
              failures = state.failures :+ SourceNavigationFailure(kind, s"source page fetch failed for ${uri.toString}: $message"),
              visited = nextvisited
            )
        }
      }
    }

  private def _absolute_uri(
    baseuri: URI,
    href: String
  ): Option[URI] =
    Option(href).map(_.trim).filter(_.nonEmpty).flatMap { value =>
      try {
        publicUri(baseuri.resolve(value).toString)
      } catch {
        case _: IllegalArgumentException => None
      }
    }

  private def _port(uri: URI): Int =
    if (uri.getPort >= 0)
      uri.getPort
    else
      Option(uri.getScheme).map(_.toLowerCase(Locale.ROOT)) match {
        case Some("https") => 443
        case Some("http") => 80
        case _ => -1
      }
}
