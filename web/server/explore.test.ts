import { describe, expect, it, vi } from 'vitest'

const pages: Record<string, unknown> = {}
vi.mock('./music.ts', async (original) => ({
  ...(await original<typeof import('./music.ts')>()),
  music: async (_endpoint: string, body: { browseId: string }) => pages[body.browseId] ?? {},
}))

const { explorePage, moodPage } = await import('./explore.ts')

const page = (sections: unknown[]) => ({
  contents: { singleColumnBrowseResultsRenderer: { tabs: [{ tabRenderer: { content: { sectionListRenderer: { contents: sections } } } }] } },
})
const runs = (text: string) => ({ runs: [{ text }] })

describe('explore', () => {
  it('reads moods with their colour, new releases and top artists', async () => {
    pages.FEmusic_explore = page([
      {
        gridRenderer: {
          items: [
            { musicNavigationButtonRenderer: { buttonText: runs('New releases'), clickCommand: { browseEndpoint: { browseId: 'FEmusic_new_releases' } } } },
            {
              musicNavigationButtonRenderer: {
                buttonText: runs('Chill'),
                solid: { leftStripeColor: 4288988671 },
                clickCommand: { browseEndpoint: { browseId: 'FEmusic_moods_and_genres_category', params: 'ggMPOg1uX1JOQWZFeDByc2Jm' } },
              },
            },
          ],
        },
      },
    ])
    pages.FEmusic_charts = page([
      {
        musicCarouselShelfRenderer: {
          header: { musicCarouselShelfBasicHeaderRenderer: { title: runs('Top artists') } },
          contents: [
            {
              musicResponsiveListItemRenderer: {
                navigationEndpoint: { browseEndpoint: { browseId: 'UCrXRY_7SVVmc6TykwhRGUNQ' } },
                flexColumns: [{ musicResponsiveListItemFlexColumnRenderer: { text: runs('Denny Caknan') } }],
              },
            },
          ],
        },
      },
    ])
    const result = await explorePage()
    expect(result.moods).toEqual([{ title: 'Chill', params: 'ggMPOg1uX1JOQWZFeDByc2Jm', color: '#a4c5ff' }])
    expect(result.topArtists.map((a) => a.name)).toEqual(['Denny Caknan'])
  })

  it('a mood page is its playlists, shelf by shelf', async () => {
    pages.FEmusic_moods_and_genres_category = {
      header: { musicHeaderRenderer: { title: runs('Chill') } },
      ...page([
        {
          musicCarouselShelfRenderer: {
            header: { musicCarouselShelfBasicHeaderRenderer: { title: runs('Coffee shop blends') } },
            contents: [{ musicTwoRowItemRenderer: { title: runs('Hits Café'), navigationEndpoint: { browseEndpoint: { browseId: 'VLRDCLAK5uy_cafe' } } } }],
          },
        },
      ]),
    }
    const mood = await moodPage('ggMPOg1uX1JOQWZFeDByc2Jm')
    expect(mood.title).toBe('Chill')
    expect(mood.sections.map((s) => [s.title, s.playlists.map((p) => p.id)])).toEqual([['Coffee shop blends', ['RDCLAK5uy_cafe']]])
  })
})
