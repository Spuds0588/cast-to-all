package dev.casttoall.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageIconsTest {
    @Test
    fun parseOrdersAppleIconsThenLargestIconsThenSocialImages() {
        val html = """
            <html><head>
              <link rel="icon" href="/favicon-32.png" sizes="32x32">
              <meta property="og:image" content="https://cdn.example/social.jpg">
              <link rel="apple-touch-icon" href="/touch.png">
              <link rel="icon" type="image/png" sizes="64x64" href="/favicon-64.png">
            </head></html>
        """.trimIndent()
        val urls = PageIcons.parse(html, "https://news.example/story/1?ref=home")
        assertEquals(
            listOf(
                "https://news.example/touch.png",
                "https://news.example/favicon-64.png",
                "https://news.example/favicon-32.png",
                "https://cdn.example/social.jpg",
            ),
            urls,
        )
    }

    @Test
    fun parseResolvesRelativeLinksAndSkipsSvgDataAndMaskIcons() {
        val html = """
            <link rel="mask-icon" href="/mask.svg">
            <link rel="icon" type="image/svg+xml" href="/vector.svg">
            <link rel="shortcut icon" href="icons/site.ico?v=1&amp;x=2">
            <link rel="icon" href="data:image/png;base64,AAAA">
            <link rel="apple-touch-icon" sizes="180x180" href="//cdn.example/touch.png">
            <meta name="twitter:image" content="/card.png">
        """.trimIndent()
        val urls = PageIcons.parse(html, "https://music.example/player/index.html")
        assertEquals(
            listOf(
                "https://cdn.example/touch.png",
                "https://music.example/player/icons/site.ico?v=1&x=2",
                "https://music.example/card.png",
            ),
            urls,
        )
    }

    @Test
    fun parseDeduplicatesAndIgnoresInvalidUrls() {
        val html = """
            <link rel="icon" href="https://site.example/icon.png" sizes="48x48">
            <link rel="icon" href="https://site.example/icon.png" sizes="96x96">
            <link rel="icon" href="javascript:alert(1)">
            <link rel="icon" href="relative.png" sizes="any">
        """.trimIndent()
        val urls = PageIcons.parse(html, "https://site.example/page")
        assertEquals(listOf("https://site.example/relative.png", "https://site.example/icon.png"), urls)
        assertTrue(PageIcons.parse("<html><body>No icons</body></html>", "https://site.example/").isEmpty())
    }
}
