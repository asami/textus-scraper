package org.simplemodeling.textus.scraper

import java.nio.charset.StandardCharsets
import java.util.Base64
import org.scalatest.Reporter
import org.scalatest.events.{Event, TestSucceeded}

/** Reports the exact ScalaTest cases that succeeded during `testAdmission`. */
final class AdmissionSuccessReporter extends Reporter {
  def apply(event: Event): Unit = event match {
    case success: TestSucceeded =>
      success.suiteClassName.foreach { suite =>
        Console.println(s"CNCF-ADMISSION-V1 succeeded ${_token(suite)}:${_token(success.testName)}")
      }
    case _ => ()
  }

  private def _token(value: String): String = Base64.getUrlEncoder.withoutPadding()
    .encodeToString(value.getBytes(StandardCharsets.UTF_8))
}
