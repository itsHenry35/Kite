package com.henry.kite.airplay.session

import java.io.IOException

class AudioReceiverDisconnectedException(cause: Exception? = null) : IOException("Audio receiver disconnected", cause)
