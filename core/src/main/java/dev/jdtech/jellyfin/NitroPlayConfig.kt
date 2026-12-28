package dev.jdtech.jellyfin

object NitroPlayConfig {
    const val APP_NAME = "NitroPlay"
    const val STATIC_SERVER_URL = "https://play.itrio.com.br"

    fun migrateServerUrl(url: String): String =
        if (url.contains("nitroplay.c-lot.co", ignoreCase = true)) {
            STATIC_SERVER_URL
        } else {
            url
        }
}
