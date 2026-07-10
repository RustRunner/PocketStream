package com.pocketstream.app.stream

/**
 * A typed representation of a video stream source.
 *
 * Centralizes URL building so that every site that constructs a stream URL
 * — fullscreen player, RTSP server input, settings display — agrees on the
 * same format and credential-redaction rules.
 */
sealed class StreamSource {

    /** The protocol scheme (rtsp, udp, ...). Useful for VLC option selection. */
    abstract val protocol: Protocol

    /** The full URL passed to LibVLC, including credentials when present. */
    abstract fun toUrl(): String

    /** A display-safe URL with credentials redacted. */
    abstract fun toDisplayUrl(): String

    enum class Protocol { RTSP, UDP }

    data class Rtsp(
        val host: String,
        val port: Int,
        val path: String,
        val username: String? = null,
        val password: String? = null,
    ) : StreamSource() {

        override val protocol = Protocol.RTSP

        override fun toUrl(): String =
            "rtsp://${userInfo()}$host:$port${normalizedPath()}"

        override fun toDisplayUrl(): String =
            "rtsp://$host:$port${normalizedPath()}"

        private fun userInfo(): String =
            if (!username.isNullOrBlank() && !password.isNullOrBlank()) {
                "$username:$password@"
            } else {
                ""
            }

        private fun normalizedPath(): String =
            if (path.startsWith("/")) path else "/$path"
    }

    data class Udp(val port: Int) : StreamSource() {
        override val protocol = Protocol.UDP
        override fun toUrl(): String = "udp://@:$port"
        override fun toDisplayUrl(): String = toUrl()
    }

    companion object {
        /**
         * Determines the protocol of a URL string. Used at IPC boundaries
         * where the URL arrives as a String (e.g., Intent extras) and only
         * the protocol is needed (for VLC option selection).
         *
         * Defaults to [Protocol.UDP] for unknown schemes — UDP is the safest
         * fallback because it adds the fewest extra options.
         */
        fun protocolOf(url: String): Protocol =
            if (url.startsWith("rtsp://")) Protocol.RTSP else Protocol.UDP

        /**
         * Redacts the userinfo (username:password@) portion of a URL string.
         * For IPC boundaries where the URL arrives as a String and must be
         * logged or displayed — never log a raw stream URL directly.
         */
        fun redactUrl(url: String): String {
            val schemeEnd = url.indexOf("://")
            if (schemeEnd < 0) return url
            val at = url.indexOf('@', schemeEnd + 3)
            if (at < 0) return url
            return url.substring(0, schemeEnd + 3) + "•••@" + url.substring(at + 1)
        }
    }
}
