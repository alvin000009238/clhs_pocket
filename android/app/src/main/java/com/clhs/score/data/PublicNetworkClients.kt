package com.clhs.score.data

import okhttp3.CookieJar
import okhttp3.OkHttpClient

/**
 * Shared baseline [OkHttpClient] for public (non-school-authenticated) network requests.
 *
 * Callers requiring customized timeouts or redirect policies derive from [httpClient] via
 * [OkHttpClient.newBuilder], sharing its underlying connection pool and dispatcher while
 * staying strictly isolated from [SchoolGradeClient] and school credentials.
 */
internal object PublicNetworkClients {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}
