# Glossary

The shared vocabulary for keep-me-informed. Terms are listed alphabetically. Use these
words in code, issues and reviews; the "Avoid" column names near-synonyms that mean
something different here.

| Term | Meaning | Avoid |
| --- | --- | --- |
| **Article** | One news story fetched from a feed: headline, link, source, publication time, excerpt, and its current review. An article is identified by its link (or feed item identity when no link exists), so the same story is not imported twice. | Story, item, post (only when speaking loosely) |
| **Category** | Exactly one value from the fixed taxonomy: `WORLD`, `POLITICS`, `BUSINESS`, `TECHNOLOGY`, `SCIENCE`, `HEALTH`, `CLIMATE`, `CULTURE`, `SPORTS`, `OTHER`. Describes the broad domain of an article. | Topic, tag, section |
| **Category filter** | Restricting the article list to one category. | — |
| **Dedupe key** | The stable fingerprint of an article's identity, derived from its normalized link (or feed item identity when there is no link). Re-fetching a feed never creates a second article with the same dedupe key. | Hash, ID |
| **Feed** | A configured RSS or Atom source watched by the app: a name, a URL, an enabled/active flag, and the outcome of its last fetch. | Source (when referring to the URL) |
| **Heuristic baseline** | The deterministic review engine that evaluates keywords, profile token overlap and consequence signals without any external service or API key. | Rule engine, fallback (unless it actually is the fallback) |
| **Heuristic fallback** | A review produced by the heuristic baseline after an LLM attempt failed while the app was in `auto` mode. Recorded so a fallback is never mistaken for an LLM review. | Fallback, heuristic |
| **Impact** | An integer from 0 to 100 measuring how consequential an article is: the severity and breadth of its consequences for the world or an informed reader. It is not sentiment, popularity, or market direction. | Importance, severity (alone), sentiment |
| **Interest profile** | The reader's persisted list of 1–20 interests, e.g. "artificial intelligence". It is the reference point for relevance. Changing it requires existing articles to be reviewed again. | Preferences, topics, user profile |
| **LLM review** | A review produced by a configured OpenAI-compatible large language model from a structured prompt. It uses the same rubric and output shape as the heuristic baseline. | AI review (ambiguous), model review |
| **Priority** | The default ranking score: `round(0.5 × relevance + 0.5 × impact)`, an integer from 0 to 100. Relevance and impact are also available as separate sort orders. | Score, rank, weight |
| **Reader** | The single person using this local installation and owning the interest profile. | User, account |
| **Refresh** | One pipeline run: fetch every active feed, persist new articles, then review all pending articles. Can be triggered by the scheduler or manually. | Sync, scrape, poll (polling is the schedule that triggers a refresh) |
| **Relevance** | An integer from 0 to 100 measuring how well an article fits the current interest profile. 0 means unrelated; 100 means directly about a core interest. | Match, affinity, personalization score |
| **Review** | The structured assessment of one article: category, subjects, relevance, impact, priority, review summary, relevance rationale, impact rationale, engine and model used, and review time. An article keeps only its current review. | Analysis, rating, verdict |
| **Review engine** | The strategy that produces a review: the heuristic baseline, an LLM, or the heuristic fallback. | Analyzer, classifier |
| **Review state** | `PENDING` (not yet reviewed), `REVIEWED` (a current review is stored) or `FAILED` (a review attempt failed and no current review exists). | Status |
| **Review summary** | A short, neutral takeaway written as part of a review; it explains what the story is and why it matters. It is not the raw feed excerpt. | Summary, excerpt, description |
| **Relevance rationale** | The reviewer's explanation of the relevance score, naming the interests matched (or not matched). | Explanation |
| **Impact rationale** | The reviewer's explanation of the impact score, naming the consequence signals or reasoning behind it. | Explanation |
| **Source** | The feed name displayed on an article (e.g. "BBC News"). Distinct from the article's link and from its author. | Publisher, origin |
| **Subject** | One of 1–5 specific topics or entities describing what an article is about, primary first (e.g. "Artificial Intelligence", "European Union"). Subjects are free-form labels, not the fixed category taxonomy. | Tag, keyword, topic (when it could mean category) |
| **Subject filter** | Restricting the article list to articles carrying a given subject, matched case-insensitively and exactly. | Tag filter |

## Rules of thumb

- **Category vs subject:** one broad category, up to five specific subjects.
- **Relevance vs impact:** relevance is about *you* (fit to the interest profile); impact is
  about *the story's consequences* (severity and breadth). A story can be highly relevant
  but low impact, or high impact but irrelevant to you.
- **Priority vs impact:** priority is the reader's blended ranking; impact is a property of
  the story alone.
- **Source vs author:** source is the configured feed name; author comes from the feed item.
- **Heuristic baseline vs heuristic fallback:** baseline is the engine chosen (or used
  because no LLM is configured); fallback is specifically an LLM failure recovered by the
  baseline in `auto` mode.
