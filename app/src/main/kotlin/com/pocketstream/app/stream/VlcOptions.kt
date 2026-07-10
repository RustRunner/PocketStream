package com.pocketstream.app.stream

/**
 * Single source of truth for LibVLC option strings.
 *
 * LibVLC accepts two kinds of options:
 *   - **LibVLC instance options** (e.g., `--network-caching=1000`) passed
 *     when constructing [org.videolan.libvlc.LibVLC].
 *   - **Per-media options** (e.g., `:network-caching=1000`) added to a
 *     [org.videolan.libvlc.Media] via `addOption(...)`.
 *
 * Use [forPlayer] / [forServer] for the former; [Media.NETWORK_CACHING] etc.
 * for the latter.
 */
object VlcOptions {

    private const val NETWORK_CACHING_MS = 1000
    private const val LIVE_CACHING_MS = 500
    private const val UDP_TIMEOUT_MS = 10000
    private const val RTSP_CLIENT_TIMEOUT_S = 10

    // Max RTP packet size for the re-stream server's output. VLC's default
    // (1400) produces 1428-byte IP datagrams, which exceed narrow VPN tunnel
    // MTUs — Tailscale's tun is 1280 — forcing IP fragmentation that VPN
    // packet filters commonly drop: RTSP connects but no video arrives.
    // 1200 + 28 bytes UDP/IPv4 overhead = 1228, safely under 1280 (and under
    // the 1232 IPv6 payload limit at that MTU). This does not affect the UDP
    // camera *input*, which sizes its own receive buffer (7×188) in VLC.
    private const val RTP_MTU_BYTES = 1200

    // LibVLC's constructor mutates the options list (appending --aout, --android-display-chroma,
    // and a chroma format when missing), so this must be a mutable ArrayList. A read-only
    // List (e.g. from buildList) makes LibVLC throw UnsupportedOperationException with no message.

    /**
     * Options for a player consuming a stream (e.g., fullscreen video).
     * The RTSP timeout is bounded so a dead source surfaces an error.
     */
    fun forPlayer(protocol: StreamSource.Protocol, debug: Boolean): ArrayList<String> = ArrayList<String>().apply {
        add("--network-caching=$NETWORK_CACHING_MS")
        add("--live-caching=$LIVE_CACHING_MS")
        when (protocol) {
            StreamSource.Protocol.RTSP -> {
                add("--rtsp-tcp")
                add("--rtsp-timeout=$RTSP_CLIENT_TIMEOUT_S")
            }
            StreamSource.Protocol.UDP -> {
                add("--udp-timeout=$UDP_TIMEOUT_MS")
            }
        }
        if (debug) add("-vvv")
    }

    /**
     * Options for the re-broadcasting RTSP server.
     * `--rtsp-timeout=0` keeps the server alive indefinitely.
     * `--mtu` caps outgoing RTP packets so they fit VPN tunnels.
     */
    fun forServer(protocol: StreamSource.Protocol, debug: Boolean): ArrayList<String> = ArrayList<String>().apply {
        add("--network-caching=$NETWORK_CACHING_MS")
        add("--live-caching=$LIVE_CACHING_MS")
        add("--mtu=$RTP_MTU_BYTES")
        when (protocol) {
            StreamSource.Protocol.RTSP -> add("--rtsp-tcp")
            StreamSource.Protocol.UDP -> add("--udp-timeout=$UDP_TIMEOUT_MS")
        }
        add("--rtsp-timeout=0")
        if (debug) add("-vvv")
    }

    /** Per-media options. Pass to `Media.addOption(...)`. */
    object Media {
        const val NETWORK_CACHING = ":network-caching=$NETWORK_CACHING_MS"
        const val LIVE_CACHING = ":live-caching=$LIVE_CACHING_MS"
        const val SOUT_KEEP = ":sout-keep"

        /**
         * Builds the `:sout` option to re-broadcast as RTSP on `host:port/path`.
         *
         * [host] should be the address selected by
         * [com.pocketstream.app.network.StreamAddressResolver] (the active
         * VPN when one is up, otherwise Wi-Fi) so the server is not exposed
         * on every interface — including cellular. Pass "0.0.0.0" only as a
         * last-resort fallback when no local address could be determined.
         */
        fun soutRtsp(host: String, port: Int, path: String): String {
            val normalizedPath = if (path.startsWith("/")) path else "/$path"
            return ":sout=#rtp{sdp=rtsp://$host:$port$normalizedPath}"
        }

        /**
         * Builds the `:sout` option to display the stream while writing it to
         * an MP4 file at [outputPath]. Caller is responsible for ensuring the
         * path contains no curly braces or commas (VLC sout chain delimiters).
         */
        fun soutRecord(outputPath: String): String =
            ":sout=#duplicate{dst=display,dst=std{access=file,mux=mp4,dst=$outputPath}}"
    }
}
