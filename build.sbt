import org.goldenport.cozy.CozyPlugin.autoImport._
import org.goldenport.cozy.CozyProjectIdentityEvidence
import sbt.Keys.*
import java.nio.charset.StandardCharsets
import java.util.Base64

lazy val projectIdentityEvidence = settingKey[CozyProjectIdentityEvidence]("Admitted project.yaml component identity evidence")
lazy val testAdmission = taskKey[Unit]("Run Scraper's basic component and public API checks")

lazy val root = project
  .in(file("."))
  .enablePlugins(org.goldenport.cozy.CozyPlugin)
  .settings(
    projectIdentityEvidence := ScraperProjectYamlBuild.admitted(cozyProjectMetadata.value, scalaBinaryVersion.value),
    organization := ScraperProjectYamlBuild.organization(projectIdentityEvidence.value),
    moduleName := ScraperProjectYamlBuild.moduleName(projectIdentityEvidence.value),
    name := moduleName.value,
    version := ScraperProjectYamlBuild.version(projectIdentityEvidence.value),
    scalaVersion := ScraperProjectYamlBuild.requiredValue(cozyProjectMetadata.value, "build.scalaVersion"),
    useCoursier := false,

    resolvers += Resolver.defaultLocal,
    resolvers += Resolver.file("Local Ivy", file(Path.userHome.absolutePath + "/.ivy2/local"))(Resolver.ivyStylePatterns),
    resolvers += "Local Maven Repository" at ("file://" + Path.userHome.absolutePath + "/.m2/repository"),
    resolvers += "SimpleModeling.org" at "https://www.simplemodeling.org/repository/maven",
    libraryDependencies ++= ScraperProjectYamlBuild.dependencies(cozyProjectMetadata.value),

    testAdmission := Def.taskDyn {
      // CNCF 0.5.2 does not provide validation metadata discovery.
      val suite = "org.simplemodeling.textus.scraper.ComponentFactorySpec"
      val tests = Seq(
        "ComponentFactory should expose a primary component factory",
        "ComponentFactory should publish the generated TextusScraper component API operations"
      )
      def token(value: String): String = Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(StandardCharsets.UTF_8))
      val selected = tests.map(name => s"${token(suite)}:${token(name)}").mkString(",")
      val reporter = "org.simplemodeling.textus.scraper.AdmissionSuccessReporter"
      val selectors = tests.map(name => " -t \"" + name + "\"").mkString
      streams.value.log.info(s"CNCF-ADMISSION-V1 selected $selected")
      Def.sequential(
        (Test / testOnly).toTask(s" $suite -- -C $reporter$selectors"),
        Def.task { streams.value.log.info("CNCF-ADMISSION-V1 completed") }
      )
    }.value,

    cozyGeneratorBackend := "cozy",
    cozyDelegateProjectDir := None,
    cozyDelegateCommand := Seq("cozy"),
    cozyCarName := ScraperProjectYamlBuild.carBaseName(projectIdentityEvidence.value),
    cozyManifestMetadata ++=
      cozyProjectMetadata.value.mapUnder("packaging.car.manifest_metadata") ++
        ScraperProjectYamlBuild.manifestMetadata(projectIdentityEvidence.value)
  )
