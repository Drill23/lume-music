package com.adriano.lumemusic

import com.adriano.lumemusic.engine.DiscNet
import com.adriano.lumemusic.engine.ImportService
import com.adriano.lumemusic.engine.InnerTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes da importação sem limite de 100 faixas (v8.0.7 / build 75):
 * - Spotify Pathfinder pagination (`fetchPlaylist` e `getAlbum`) + token do embed
 * - YouTube Music continuation token escopado ao shelf da playlist
 * - Invariante: capa da playlist do Spotify nunca é carimbada nas faixas individuais
 */
class ImportUnlimitedTest {

    @Test
    fun extractsAccessTokenFromSpotifyEmbedHtml() {
        val html = """
            <html><body><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"settings":{"session":{"accessToken":"BQTestAnonToken123"}},"data":{"entity":{"name":"Teste"}}}}}}
            </script></body></html>
        """.trimIndent()
        assertEquals("BQTestAnonToken123", ImportService.extractSpotifyAccessToken(html))
    }

    @Test
    fun parsesSpotifyPathfinderPlaylistPageAndPreservesInvariants() {
        val raw = """
            {
              "data": {
                "playlistV2": {
                  "name": "Mega Playlist 5000",
                  "images": { "items": [{ "sources": [{ "url": "https://mosaic.scdn.co/640/abc" }] }] },
                  "content": {
                    "totalCount": 5295,
                    "items": [
                      {
                        "itemV2": {
                          "data": {
                            "__typename": "Track",
                            "uri": "spotify:track:7dS5EaCoMnN7DzlpT6aRn2",
                            "name": "Take Me To Church",
                            "trackDuration": { "totalMilliseconds": 241688 },
                            "contentRating": { "label": "EXPLICIT" },
                            "albumOfTrack": { "name": "Hozier (Deluxe)" },
                            "artists": { "items": [{ "profile": { "name": "Hozier" } }] }
                          }
                        }
                      },
                      {
                        "itemV2": {
                          "data": {
                            "__typename": "LocalTrack",
                            "name": ""
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val json = DiscNet.parse(raw)
        assertNotNull(json)
        val page = ImportService.parseSpotifyPathfinderPlaylistPage(json!!)
        assertEquals("Mega Playlist 5000", page.name)
        assertEquals("https://mosaic.scdn.co/640/abc", page.cover)
        assertEquals(5295, page.totalCount)
        assertEquals(2, page.rawCount) // inclui item ignorado para offset avançar corretamente
        assertEquals(1, page.tracks.size)
        val t = page.tracks.first()
        assertEquals("sp_7dS5EaCoMnN7DzlpT6aRn2", t.id)
        assertEquals("Take Me To Church", t.title)
        assertEquals("Hozier", t.artist)
        assertEquals("Hozier (Deluxe)", t.album)
        assertEquals("", t.artworkURL) // nunca carimba capa da playlist
        assertTrue(t.isExplicit)
        assertEquals(241.688, t.duration, 0.01)
    }

    @Test
    fun parsesSpotifyPathfinderAlbumPage() {
        val raw = """
            {
              "data": {
                "albumUnion": {
                  "tracks": {
                    "totalCount": 140,
                    "items": [
                      {
                        "track": {
                          "uri": "spotify:track:574y1r7o2tRA009FW0LE7v",
                          "name": "Speak to Me",
                          "duration": { "totalMilliseconds": 64333 },
                          "contentRating": { "label": "NONE" },
                          "artists": { "items": [{ "profile": { "name": "Pink Floyd" } }] }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val page = ImportService.parseSpotifyPathfinderAlbumPage(DiscNet.parse(raw)!!, "The Dark Side of the Moon")
        assertEquals(140, page.totalCount)
        assertEquals(1, page.rawCount)
        assertEquals(1, page.tracks.size)
        assertEquals("sp_574y1r7o2tRA009FW0LE7v", page.tracks[0].id)
        assertEquals("The Dark Side of the Moon", page.tracks[0].album)
        assertEquals("Pink Floyd", page.tracks[0].artist)
    }

    @Test
    fun extractsPlaylistScopedYtmContinuationAndIgnoresUnrelatedShelves() {
        val withPlaylistCont = DiscNet.parse(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicPlaylistShelfRenderer": {
                            "contents": [
                              {
                                "continuationItemRenderer": {
                                  "continuationEndpoint": {
                                    "continuationCommand": { "token": "YTM_PAGE_2_TOKEN" }
                                  }
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent(),
        )!!
        assertEquals("YTM_PAGE_2_TOKEN", InnerTube.extractPlaylistContinuation(withPlaylistCont))

        val unrelatedOnly = DiscNet.parse(
            """
            {
              "musicCarouselShelfRenderer": {
                "contents": [
                  { "continuationItemRenderer": { "continuationEndpoint": { "continuationCommand": { "token": "SHOULD_IGNORE" } } } }
                ]
              }
            }
            """.trimIndent(),
        )!!
        assertNull(InnerTube.extractPlaylistContinuation(unrelatedOnly))
    }
}
