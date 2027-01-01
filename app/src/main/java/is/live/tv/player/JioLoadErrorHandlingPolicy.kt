package `is`.live.tv.player

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import `is`.live.tv.data.jio.JioApiClient

/**
 * Ported from F-e-n-y-x/JioTV-AndroidTV-:
 * Jio's live stream URLs carry a short-lived Akamai `__hdnea__` token (~120s).
 * Retrying HTTP 403/404/410 on Jio hosts lets the ResolvingDataSource rewrite
 * the request with a refreshed token without dropping quality or flashing black.
 * Third-party relay hosts fail fast on manifest errors so fallback is instant.
 */
@UnstableApi
class JioLoadErrorHandlingPolicy(
    private val tokenRetryLimit: Int = 2
) : DefaultLoadErrorHandlingPolicy(4) {

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo
    ): LoadErrorHandlingPolicy.FallbackSelection? {
        val ex = loadErrorInfo.exception
        if (ex is HttpDataSource.InvalidResponseCodeException &&
            retryInsteadOfFallback(
                ex.responseCode,
                loadErrorInfo.errorCount,
                tokenRetryLimit,
                isJioHost(ex.dataSpec.uri.host)
            )
        ) {
            return null
        }
        return super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val ex = loadErrorInfo.exception
        if (ex is HttpDataSource.InvalidResponseCodeException) {
            val code = ex.responseCode
            val url = ex.dataSpec.uri.toString()
            if (!isJioHost(ex.dataSpec.uri.host)) {
                val isManifest = loadErrorInfo.mediaLoadData.dataType == C.DATA_TYPE_MANIFEST
                outsideRetryDelayMs(code, loadErrorInfo.errorCount, isManifest)?.let { return it }
            }
            if (code == 403 && JioApiClient.isStreamTokenExpired(url)) {
                return C.TIME_UNSET
            }
            if (code == 403 || code == 404 || code == 410) {
                return if (loadErrorInfo.errorCount <= tokenRetryLimit) {
                    500L * loadErrorInfo.errorCount
                } else {
                    C.TIME_UNSET
                }
            }
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }

    internal companion object {
        fun isJioHost(host: String?): Boolean {
            val h = host?.lowercase() ?: return true
            return h == "jio.com" || h.endsWith(".jio.com")
        }

        fun retryInsteadOfFallback(code: Int, errorCount: Int, limit: Int, jioHost: Boolean = true): Boolean =
            jioHost && (code == 403 || code == 404 || code == 410) && errorCount <= limit

        fun outsideRetryDelayMs(code: Int, errorCount: Int, isManifest: Boolean): Long? {
            if (code != 404 && code != 410 && code !in 500..599) return null
            val maxRetries = if (isManifest) 2 else 3
            return if (errorCount <= maxRetries) 500L * errorCount else C.TIME_UNSET
        }
    }
}
