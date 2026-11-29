package io.github.lumiagg.gestureevo.sideappindex

import androidx.core.net.toUri
import io.github.lumiagg.gestureevo.utils.ACTION_DELAY_PARAMETER
import io.github.lumiagg.gestureevo.utils.parseActionDelayMs

internal fun sideAppIndexOpensImmediately(link: String?): Boolean =
    parseActionDelayMs(link?.toUri()?.getQueryParameter(ACTION_DELAY_PARAMETER)) == 0L
