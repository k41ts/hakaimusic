import { describe, expect, it } from 'vitest'
import { parseArtistPage } from './artist.ts'
import { parseMusicTracks } from './music.ts'

const runs = (...texts: (string | { text: string; browseId: string; pageType?: string })[]) => ({
  runs: texts.map((t) =>
    typeof t === 'string'
      ? { text: t }
      : {
          text: t.text,
          navigationEndpoint: {
            browseEndpoint: {
              browseId: t.browseId,
              browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType: t.pageType ?? 'MUSIC_PAGE_TYPE_ARTIST' } },
            },
          },
        },
  ),
})
const thumb = (url: string) => ({ musicThumbnailRenderer: { thumbnail: { thumbnails: [{ url }] } } })
const nav = (browseId: string, pageType: string) => ({
  browseEndpoint: { browseId, browseEndpointContextSupportedConfigs: { browseEndpointContextMusicConfig: { pageType } } },
})
const twoRow = (item: object) => ({ musicTwoRowItemRenderer: item })
const carousel = (title: string, items: object[]) => ({
  musicCarouselShelfRenderer: { header: { musicCarouselShelfBasicHeaderRenderer: { title: runs(title) } }, contents: items },
})

const ARTIST = 'UC_DHlXllTSMB8pTC38_leFg'
const column = (text: object) => ({ musicResponsiveListItemFlexColumnRenderer: { text } })

function page(sections: object[]) {
  return {
    header: {
      musicImmersiveHeaderRenderer: {
        title: runs('Tulus'),
        monthlyListenerCount: runs('51.7M monthly audience'),
        subscriptionButton: { subscribeButtonRenderer: { subscriberCountText: runs('2.4M') } },
        thumbnail: { musicThumbnailRenderer: { thumbnail: { thumbnails: [{ url: 'https://lh3.googleusercontent.com/banner=w1440-h600' }] } } },
      },
    },
    contents: { singleColumnBrowseResultsRenderer: { tabs: [{ tabRenderer: { content: { sectionListRenderer: { contents: sections } } } }] } },
  }
}

const topSongs = {
  musicShelfRenderer: {
    title: { runs: [{ text: 'Top songs', navigationEndpoint: nav('VLOLAK5uy_songs', 'MUSIC_PAGE_TYPE_PLAYLIST') }] },
    contents: [
      {
        musicResponsiveListItemRenderer: {
          playlistItemData: { videoId: 'aaaaaaaaaaa' },
          flexColumns: [column(runs('Teh Hijau')), column(runs({ text: 'Tulus', browseId: ARTIST })), column(runs('274M plays')), column(runs({ text: 'Teh Hijau', browseId: 'MPREb_x', pageType: 'MUSIC_PAGE_TYPE_ALBUM' }))],
        },
      },
    ],
  },
}

describe('parseArtistPage', () => {
  it('reads the header, popular songs with plays, releases, playlists, related artists and about', () => {
    const parsed = parseArtistPage(
      ARTIST,
      page([
        topSongs,
        carousel('Albums', [
          twoRow({
            title: runs('Manusia'),
            subtitle: runs('2022'),
            navigationEndpoint: nav('MPREb_1', 'MUSIC_PAGE_TYPE_ALBUM'),
            thumbnailRenderer: thumb('https://lh3.googleusercontent.com/a=w120-h120-l90-rj'),
            thumbnailOverlay: { content: { playNavigationEndpoint: { watchPlaylistEndpoint: { playlistId: 'OLAK5uy_album' } } } },
          }),
        ]),
        carousel('Singles & EPs', [
          twoRow({
            title: runs('Adaptasi'),
            subtitle: runs('EP', ' • ', '2020'),
            navigationEndpoint: nav('MPREb_2', 'MUSIC_PAGE_TYPE_ALBUM'),
            thumbnailOverlay: { content: { playNavigationEndpoint: { watchPlaylistEndpoint: { playlistId: 'OLAK5uy_ep' } } } },
          }),
        ]),
        carousel('Featured on', [
          twoRow({ title: runs('Presenting Tulus'), subtitle: runs('Playlist • YouTube Music'), navigationEndpoint: nav('VLRDCLAK5uy_x', 'MUSIC_PAGE_TYPE_PLAYLIST') }),
        ]),
        carousel('Fans might also like', [
          twoRow({ title: runs('Hivi!'), subtitle: runs('2.6M monthly audience'), navigationEndpoint: nav('UCm3MpJ0pxWLTeQA1xHPQFwA', 'MUSIC_PAGE_TYPE_ARTIST') }),
        ]),
        { musicDescriptionShelfRenderer: { description: runs('An Indonesian singer.'), subheader: runs('1,948,486,397 views') } },
      ]),
    )!
    expect(parsed.name).toBe('Tulus')
    expect(parsed.monthlyListeners).toBe('51.7M')
    expect(parsed.subscribers).toBe('2.4M')
    expect(parsed.bannerUrl).toContain('=w1440-h600-p')
    expect(parsed.popular).toEqual([expect.objectContaining({ id: 'aaaaaaaaaaa', title: 'Teh Hijau', artist: 'Tulus', plays: '274M plays' })])
    expect(parsed.songsPlaylistId).toBe('VLOLAK5uy_songs')
    expect(parsed.albums).toEqual([expect.objectContaining({ playlistId: 'OLAK5uy_album', title: 'Manusia', kind: 'Album', year: '2022' })])
    expect(parsed.singles).toEqual([expect.objectContaining({ playlistId: 'OLAK5uy_ep', kind: 'EP', year: '2020' })])
    expect(parsed.featuredOn).toEqual([expect.objectContaining({ id: 'RDCLAK5uy_x', author: 'YouTube Music' })])
    expect(parsed.related).toEqual([expect.objectContaining({ id: 'UCm3MpJ0pxWLTeQA1xHPQFwA', name: 'Hivi!' })])
    expect(parsed.about).toBe('An Indonesian singer.')
  })

  it('is not an artist page when there is no music on it', () => {
    const videosOnly = page([
      carousel('Videos', [twoRow({ title: runs('Vlog'), navigationEndpoint: { watchEndpoint: { videoId: 'bbbbbbbbbbb' } } })]),
    ])
    expect(parseArtistPage(ARTIST, videosOnly)).toBeNull()
    expect(parseArtistPage(ARTIST, {})).toBeNull()
  })
})

describe('parseMusicTracks', () => {
  it('takes a playlist row’s length from its own column on the right', () => {
    const [track] = parseMusicTracks({
      musicResponsiveListItemRenderer: {
        playlistItemData: { videoId: 'aaaaaaaaaaa' },
        flexColumns: [column(runs('Teh Hijau')), column(runs({ text: 'Tulus', browseId: ARTIST }))],
        fixedColumns: [{ musicResponsiveListItemFixedColumnRenderer: { text: runs('3:33') } }],
      },
    })
    expect(track.durationMs).toBe(213_000)
  })
})
