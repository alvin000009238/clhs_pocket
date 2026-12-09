package com.clhs.score.data

import okhttp3.CookieJar
import okhttp3.OkHttpClient

/**
 * Derive public clients from [httpClient] via [OkHttpClient.newBuilder] to share the connection pool and dispatcher.
 * Keep school session credentials isolated in [SchoolGradeClient].
 */
internal object PublicNetworkClients {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}
