package io.github.cstone1983.pantry.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddressTest {
  @Test fun keepsPlainHttpsAddresses() {
    assertEquals("https://pantry.stoneyshome.com", ServerAddress.clean("https://pantry.stoneyshome.com"))
    assertEquals("https://pantry.stoneyshome.com", ServerAddress.clean("  https://Pantry.StoneysHome.com/ "))
    assertEquals("https://pantry.example:8443", ServerAddress.clean("https://pantry.example:8443"))
    assertEquals("https://pantry.example", ServerAddress.clean("https://pantry.example:443"))
  }

  @Test fun refusesAnythingElse() {
    assertNull(ServerAddress.clean(null))
    assertNull(ServerAddress.clean(""))
    assertNull(ServerAddress.clean("http://pantry.example"))
    assertNull(ServerAddress.clean("pantry.example"))
    assertNull(ServerAddress.clean("https://pantry.example/api"))
    assertNull(ServerAddress.clean("https://pantry.example?x=1"))
    assertNull(ServerAddress.clean("https://pantry.example#top"))
    assertNull(ServerAddress.clean("https://me@pantry.example"))
  }
}
