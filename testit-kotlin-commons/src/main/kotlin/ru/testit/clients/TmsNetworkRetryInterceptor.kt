package ru.testit.clients

import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.slf4j.LoggerFactory
import java.io.IOException

class TmsNetworkRetryInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var attempt = 1
        while (true) {
            try {
                val response = chain.proceed(request)
                val body = response.body
                if (body == null) return response
                val bytes = body.bytes()
                return response.newBuilder()
                    .body(bytes.toResponseBody(body.contentType()))
                    .build()
            } catch (e: IOException) {
                if (attempt >= MAX_ATTEMPTS) throw e
                val delay = BACKOFF_MS[attempt - 1]
                LOGGER.warn(
                    "TMS {} {} failed (attempt {}/{}): {}; retry in {}ms",
                    request.method, request.url.encodedPath, attempt, MAX_ATTEMPTS, e.message, delay
                )
                Thread.sleep(delay)
                attempt++
            }
        }
    }

    companion object {
        const val MAX_ATTEMPTS = 15
        val BACKOFF_MS = longArrayOf(
            1000, 2000, 4000, 4000, 4000, 4000, 4000,
            4000, 4000, 4000, 4000, 4000, 4000, 4000
        )
        private val LOGGER = LoggerFactory.getLogger(TmsNetworkRetryInterceptor::class.java)
    }
}
