# Roadmap

Munin is version control for what you watch. Every short video that holds your attention becomes a private record of its creator, caption, topic and source, linked to everything related to it in a graph you can search.

This page separates what exists from what comes next. The [status table in the README](../README.md#status) records what has been tested and how.

## Focus now: master Reels and Shorts

The long-term goal is one memory for all short-form video. Today, all of Munin's capture work goes into doing two platforms properly.

| Platform | Stage | Notes |
| --- | --- | --- |
| Instagram Reels | Focus | Captured on a real phone |
| YouTube Shorts | Focus | Built and unit-tested; phone test pending |
| Chrome extension | Built | Captures YouTube Shorts and Instagram Reels on the desktop sites, in a side panel with the web app; unit-tested, not yet on the Chrome Web Store |

Mastering a platform means:

- **The right reel, every time.** Swipes, loops, returns and repeated captions never create a wrong or duplicate memory.
- **Everything the player shows.** The creator, the caption, the music line and visible counts, each stored with where it came from.
- **True watch time.** A pause, a locked screen or another app doesn't count as watching.
- **Every way in.** Each route to the player works, and every private screen around it is refused.
- **Ads kept out.** A sponsored reel doesn't become a memory.
- **Any language and layout.** Capture holds up across interface languages, font sizes and screen shapes.
- **Honest when it breaks.** If an app update changes its screens, Munin reads nothing and says so.
- **Light on the phone.** Capture stays cheap enough to leave running.

## Long term: all short-form video

Munin captures through per-platform adapters, so a new platform feeds the same vault, privacy router and graph without changing them. Once Reels and Shorts are mastered, the roadmap continues with:

- LinkedIn video
- Facebook Reels
- Snapchat Spotlight
- TikTok, in regions where the app is available
- X and Reddit, only their dedicated vertical players
- Regional apps such as Moj and Josh
- Desktop capture for platforms with a dedicated web player
- One video recognized across platforms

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

**In the #BuildHybridAI submission**

1. Gemini Nano 4 and hybrid inference behind every AI feature, through Firebase AI Logic. Done on Android and the web.
2. Reels and Shorts mastery, as defined above. Watch time, capture survival and reel identity are done; the schema that stores loops, the music line, visible counts and ads is next.
3. The web app, hosted on Firebase Hosting, and the Chrome extension. Done.
4. Full verification on real devices, last.

**Not in the submission, and next**

1. Memory Graph v2: store the music line and visible counts, write every relationship the data supports, and add the graph view on Android and the web.
2. Repository views: the activity calendar, topic digests and a clear path into What Changed.
3. Shared cards: a card shared as a link that opens on the web, with Firebase Authentication and Firestore.
4. Backups that carry the whole graph. Today a backup carries memories with their provenance.
5. The screen-reading tier, once on-device OCR can run without a telemetry transport.

**After that**

1. Per-platform surface profiles.
2. New platforms, in the order listed above.
3. One video recognized across platforms.
