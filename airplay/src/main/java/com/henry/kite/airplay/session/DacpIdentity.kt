package com.henry.kite.airplay.session

import java.security.SecureRandom
import java.util.Locale

/** Separate unpredictable credentials for each advertised legacy remote-control service. */
class DacpIdentity {
    val id = String.format(Locale.ROOT, "%016X", random.nextLong())
    val token = (100_000_000 + random.nextInt(900_000_000)).toString()

    private companion object {
        val random = SecureRandom()
    }
}
