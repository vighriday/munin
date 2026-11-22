# Roadmap

Munin is version control for what you watch. Every short video that holds your attention becomes a private record of its creator, caption, topic and source, linked to everything related to it in a graph you can search.

This page separates what exists from what comes next. The [status table in the README](../README.md#status) records what has been tested and how.

## One memory for all short-form video

Short-form video no longer lives in one app. Munin captures through per-platform adapters, so a new platform feeds the same vault, privacy router and graph without changing them.

| Platform | Stage | Notes |
| --- | --- | --- |
| Instagram Reels | Available | Captured on a real phone |
| YouTube Shorts | Available | Built and unit-tested; phone test pending |
| LinkedIn video | Next | The first new platform |
| Facebook Reels | Planned | |
| Snapchat Spotlight | Planned | |
| TikTok | Planned | In regions where the app is available |
| X and Reddit video | Planned | Only their dedicated vertical players |
| Regional apps such as Moj and Josh | Planned | Important for Hindi and other Indian-language viewers |
| Chrome extension | In development | YouTube Shorts first, then platforms with a dedicated web player |

LinkedIn comes first because its video feed carries work-related learning that people want to find again. It also holds private surfaces such as messages and job applications, so it will test the capture rules properly.

### What every new platform must pass

A platform is listed as available only after all of these are true:

1. **Its own surface rules.** Deny rules and player proof live in a profile for that platform, so one app's markers can't weaken another's. Today's shared classifier is split into per-app profiles before the first new adapter lands.
2. **Real fixtures.** Structure dumps from the real app, with all text redacted, become the adapter's test fixtures.
3. **Two independent signals.** A screen counts as a player only when two separate signals prove it.
4. **Refusal tests.** Messages, comments, stories, feeds, search, profiles and password fields are all refused, in tests and on a phone.
5. **A device test.** The adapter runs on a real phone before its status changes.
6. **User control.** The app gets its own switch in Settings, and `docs/PRIVACY.md` names exactly what is read from it.

These rules do not change from one platform to the next: capture stays read-only, an unrecognized screen is refused, and images never leave the device.

## A repository for your attention

GitHub made code history something you can browse, question and trust. Munin does the same for what you watch.

| In a code repository | In Munin | Stage |
| --- | --- | --- |
| Repository | Your encrypted vault | Built |
| Commit | One watched reel, with its time, creator, caption and attention | Built |
| History | Consumed, your full watch history | Built |
| Blame | Every field records its source and confidence | Built |
| Search | Recall, across words, meaning, attention and connections | Built |
| Diff | What Changed, this week against the last | Built; entry point in progress |
| Clone | An encrypted backup you control | Built for memories; the full graph is next |
| README | A digest written for each topic | In progress |
| Network graph | The Memory Graph, explorable on screen | Data partly built; view is next |
| Contribution graph | A calendar of what you watched and learned | Next |
| Sharing a link | A shared card that opens on the web | Planned |

## The Memory Graph

The graph connects reels to the creators, topics, sessions, sounds and things inside them. Its vocabulary has twelve relationships. Four are written today, and the rest are the next step.

| Relationship | What it connects | Stage |
| --- | --- | --- |
| `created_by` | A reel to its creator | Written today |
| `belongs_to_topic` | A reel to its topic | Written today |
| `part_of_session` | A viewing session to its reels | Written today |
| `same_content_as` | A reel to its content identity, across rewatches | Written today |
| `uses_sound` | A reel to its music line | Next; the music line must be stored first |
| `mentions` | A reel to a product, place or person named on its card | Next |
| `co_occurs_with` | Two things that appear in the same reel | Next |
| `appears_in` | A creator tagged in another creator's reel | Next |
| `similar_to` | Reels with nearby meaning | Next; needs an embedding model |
| `repost_of` | The same video posted again, including on another platform | Next |
| `derived_from` | A summary, card or translation to the reel it came from | Next |
| `watched` | You to a reel, weighted by attention | Next |

Once more platforms are connected, `repost_of` and `same_content_as` let Munin recognize one video across several apps.

## Order of work

**For the #BuildHybridAI submission**

1. Hybrid inference behind every AI feature, through Firebase AI Logic.
2. Memory Graph v2: store the music line and visible counts, write every relationship the data supports, and add the graph view on Android and the web.
3. Repository views: the activity calendar, topic digests and a clear path into What Changed.
4. The Chrome extension and shared cards.
5. Device verification, including redacted structure dumps from LinkedIn video.

**Next**

1. Per-platform surface profiles.
2. The LinkedIn video adapter, built from those dumps and tested on a phone.
3. Facebook Reels and Snapchat Spotlight.

**Later**

1. TikTok, X, Reddit and regional short-video apps.
2. One video recognized across platforms.
3. Desktop capture for platforms with a dedicated web player.
