package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.common.Texts;
import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, transparent baseline reviewer that needs no network or API key.
 *
 * <h2>Scoring formulas</h2>
 *
 * <p>All inputs are reduced with the package-private {@code ReviewText} helper:
 * lower-cased, lightly singularised, stopword-free content tokens. Whole-token (or
 * contiguous token-phrase) matching is used, never substring matching. Lexicons and
 * weights live in {@code HeuristicLexicon}.</p>
 *
 * <h3>Category</h3>
 * <pre>
 * categoryScore(c) = sum over keywords k of c:
 *     weight(k) * (3 * [k occurs in title] + 1 * [k occurs in excerpt])
 * </pre>
 * <p>The highest-scoring category wins. Ties are resolved by {@link Category} enum
 * order (WORLD, POLITICS, …). A category needs a score of at least 2 to win;
 * otherwise the story is {@link Category#OTHER}. A single weight-1 title keyword (score 3) is already strong
 * enough, while one weight-1 excerpt keyword (score 1) is not. This is why title
 * matches weigh more than excerpt matches.</p>
 *
 * <h3>Relevance</h3>
 * <p>Each profile interest is compared against the title and excerpt as content
 * tokens. An interest's <em>fit</em> is in {@code [0, 1]}:</p>
 * <pre>
 * tokenCoverage = (2 * titleTokensMatched + 1 * excerptOnlyTokensMatched) / (2 * distinctInterestTokens)
 * fit           = max(tokenCoverage over the interest phrase and its fixed alias phrases)
 * </pre>
 * <p>Title tokens therefore weigh twice as much as excerpt-only tokens; a full phrase
 * in the title gives fit 1.00, the same phrase only in the excerpt gives 0.50. Alias
 * phrases ({@code HeuristicLexicon.INTEREST_ALIASES}) cover common shorthand such as
 * "AI" for "artificial intelligence". For interests {@code i}:</p>
 * <pre>
 * bestFit  = max(fit_i)
 * extraFit = min(1.0, sum(fit_i) - bestFit)
 * relevance = round(100 * (0.75 * bestFit + 0.25 * extraFit))
 * </pre>
 * <p>So one fully matched interest scores 75, two fully matched interests score 100,
 * and an unrelated story scores 0. An interest counts as <em>matched</em> for subjects
 * and rationales when {@code fit >= 0.5}; a fit between 0 and 0.5 is reported as a
 * partial match; a fit of 0 is reported as missing.</p>
 *
 * <h3>Impact</h3>
 * <pre>
 * consequencePoints = min(45, sum of consequence signal weights)
 * breadthPoints     = min(15, sum of breadth signal weights)
 *                       (a term counts full weight if it occurs in the title, half
 *                        weight if it occurs only in the excerpt)
 * impact = round(categoryBaseline + consequencePoints + breadthPoints), clamped 0..100
 * </pre>
 * <p>Category baselines (WORLD 36, POLITICS 34, BUSINESS 30, TECHNOLOGY 28, SCIENCE 26,
 * HEALTH 30, CLIMATE 34, CULTURE 18, SPORTS 16, OTHER 16) reflect how consequential a
 * story in that section usually is. High-consequence terms (war, killed, disaster,
 * crisis, sanctions, election, regulation, breach, bankruptcy, rate decision,
 * breakthrough, outbreak, …) add consequence points; breadth terms (global, nationwide,
 * millions, thousands, …) add breadth points. A routine business story with no signals
 * scores 30, while "War erupts as thousands killed in global crisis" in WORLD scores 77
 * (36 baseline + 12 war + 11 killed + 9 crisis + 6 global + 3 thousands).</p>
 *
 * <h3>Subjects</h3>
 * <ol>
 *   <li>Matched profile interests (fit {@code >= 0.5}), strongest fit first and then
 *       profile order; these come first and are the primary subjects.</li>
 *   <li>Proper nouns and acronyms mined from a sentence-case title, in title order:
 *       all-caps acronyms (2–6 characters), camel-case brands ("iPhone", "eBay"), and
 *       runs of capitalized words that contain at least one non-headline-starter token
 *       ("European Union", "New York", "Apple"). All-caps headlines ("Global Leaders
 *       Meet To Discuss Climate") are detected and contribute only acronyms and
 *       camel-case brands, so every capitalized word is not mistaken for an entity.</li>
 *   <li>The category label, only when nothing else produced a subject.</li>
 * </ol>
 * <p>Tags are trimmed, whitespace-collapsed, deduplicated case-insensitively, capped
 * at 5 entries and 80 characters each.</p>
 *
 * <h3>Summary and rationales</h3>
 * <p>Rationales show the matched/partial/missing interests and the detected impact
 * signals (or say "none") together with the arithmetic above. The summary states the
 * category, relevance and impact takeaway and explicitly says that no LLM was used;
 * it never adds facts that are not present in the input or the lexicons. All text is
 * bounded to the {@link ReviewResult} limits.</p>
 */
@Component
public class HeuristicReviewEngine implements ReviewEngine {

    /** Weight of the best interest fit in the relevance formula. */
    static final double RELEVANCE_BEST_WEIGHT = 0.75;
    /** Weight of the remaining (capped) interest fits in the relevance formula. */
    static final double RELEVANCE_EXTRA_WEIGHT = 0.25;
    /** A title token is worth this many excerpt tokens in the fit calculation. */
    static final double TITLE_TOKEN_WEIGHT = 2.0;
    /** Excerpt-only tokens contribute this unit of fit. */
    static final double EXCERPT_TOKEN_WEIGHT = 1.0;
    /** Minimum fit for an interest to be treated as matched (subject/rationale). */
    static final double MATCHED_FIT_THRESHOLD = 0.5;
    /** Impact labels: high >= 70, moderate >= 45, low otherwise. */
    static final int IMPACT_HIGH_THRESHOLD = 70;
    static final int IMPACT_MODERATE_THRESHOLD = 45;
    /** Maximum number of words in a proper-noun phrase mined from the title. */
    static final int MAX_ENTITY_TOKENS = 5;

    private static final Pattern TITLE_WORD = Pattern.compile("[\\p{L}][\\p{L}\\p{N}'\u2019]*");

    @Override
    public ReviewEngineType type() {
        return ReviewEngineType.HEURISTIC;
    }

    @Override
    public ReviewResult review(ReviewInput input) {
        Objects.requireNonNull(input, "input");
        List<String> titleTokens = ReviewText.contentTokens(input.title());
        List<String> excerptTokens = ReviewText.contentTokens(input.excerpt());

        CategorySignal categorySignal = detectCategory(titleTokens, excerptTokens);
        Category category = categorySignal.category();

        List<InterestFit> fits = computeInterestFits(input.interests(), titleTokens, excerptTokens);
        Relevance relevance = computeRelevance(fits);
        List<String> subjects = buildSubjects(fits, input.title(), category);
        Impact impact = computeImpact(category, titleTokens, excerptTokens);

        String summary = buildSummary(category, categorySignal, fits, relevance, impact);
        String relevanceRationale = buildRelevanceRationale(fits, relevance);
        String impactRationale = buildImpactRationale(category, impact);

        return new ReviewResult(
                category,
                subjects,
                relevance.score(),
                impact.score(),
                summary,
                relevanceRationale,
                impactRationale,
                ReviewEngineType.HEURISTIC,
                null);
    }

    // ------------------------------------------------------------------ category

    private static CategorySignal detectCategory(List<String> titleTokens, List<String> excerptTokens) {
        Category best = Category.OTHER;
        int bestScore = 0;
        for (Category candidate : Category.values()) {
            int score = 0;
            for (HeuristicLexicon.Term term : HeuristicLexicon.categoryTerms(candidate)) {
                if (ReviewText.containsPhrase(titleTokens, term.tokens())) {
                    score += term.weight() * HeuristicLexicon.CATEGORY_TITLE_POINTS;
                }
                if (ReviewText.containsPhrase(excerptTokens, term.tokens())) {
                    score += term.weight() * HeuristicLexicon.CATEGORY_EXCERPT_POINTS;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        if (bestScore < HeuristicLexicon.CATEGORY_MIN_SCORE) {
            return new CategorySignal(Category.OTHER, bestScore, false);
        }
        return new CategorySignal(best, bestScore, true);
    }

    // ----------------------------------------------------------------- relevance

    private static List<InterestFit> computeInterestFits(List<String> interests, List<String> titleTokens,
                                                         List<String> excerptTokens) {
        if (interests == null || interests.isEmpty()) {
            return List.of();
        }
        Set<String> titleSet = new LinkedHashSet<>(titleTokens);
        Set<String> excerptSet = new LinkedHashSet<>(excerptTokens);
        List<InterestFit> fits = new ArrayList<>(interests.size());
        for (int index = 0; index < interests.size(); index++) {
            String raw = interests.get(index);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String label = cleanInterestLabel(raw);
            List<String> baseTokens = ReviewText.contentTokens(raw);
            double fit = baseTokens.isEmpty() ? 0.0 : variantFit(baseTokens, titleSet, excerptSet);
            for (String alias : HeuristicLexicon.aliasesFor(baseTokens)) {
                List<String> aliasTokens = ReviewText.contentTokens(alias);
                if (!aliasTokens.isEmpty()) {
                    fit = Math.max(fit, variantFit(aliasTokens, titleSet, excerptSet));
                }
            }
            fits.add(new InterestFit(label, fit, index));
        }
        return List.copyOf(fits);
    }

    private static double variantFit(List<String> variantTokens, Set<String> titleTokens, Set<String> excerptTokens) {
        Set<String> distinct = new LinkedHashSet<>(variantTokens);
        if (distinct.isEmpty()) {
            return 0.0;
        }
        int titleMatches = 0;
        int excerptOnlyMatches = 0;
        for (String token : distinct) {
            if (titleTokens.contains(token)) {
                titleMatches++;
            } else if (excerptTokens.contains(token)) {
                excerptOnlyMatches++;
            }
        }
        return (TITLE_TOKEN_WEIGHT * titleMatches + EXCERPT_TOKEN_WEIGHT * excerptOnlyMatches)
                / (TITLE_TOKEN_WEIGHT * distinct.size());
    }

    private static Relevance computeRelevance(List<InterestFit> fits) {
        if (fits.isEmpty()) {
            return new Relevance(0, 0.0, 0.0);
        }
        double bestFit = 0.0;
        double fitSum = 0.0;
        for (InterestFit fit : fits) {
            bestFit = Math.max(bestFit, fit.fit());
            fitSum += fit.fit();
        }
        double extraFit = Math.min(1.0, Math.max(0.0, fitSum - bestFit));
        int score = clamp((int) Math.round(100.0 * (RELEVANCE_BEST_WEIGHT * bestFit + RELEVANCE_EXTRA_WEIGHT * extraFit)), 0, 100);
        return new Relevance(score, bestFit, extraFit);
    }

    // ------------------------------------------------------------------- impact

    private static Impact computeImpact(Category category, List<String> titleTokens, List<String> excerptTokens) {
        int baseline = HeuristicLexicon.baseline(category);
        List<SignalHit> consequenceHits = signalHits(HeuristicLexicon.consequenceSignals(), titleTokens, excerptTokens);
        List<SignalHit> breadthHits = signalHits(HeuristicLexicon.breadthSignals(), titleTokens, excerptTokens);
        double consequencePoints = Math.min(HeuristicLexicon.CONSEQUENCE_CAP,
                consequenceHits.stream().mapToDouble(SignalHit::points).sum());
        double breadthPoints = Math.min(HeuristicLexicon.BREADTH_CAP,
                breadthHits.stream().mapToDouble(SignalHit::points).sum());
        int score = clamp((int) Math.round(baseline + consequencePoints + breadthPoints), 0, 100);
        return new Impact(score, baseline, consequencePoints, breadthPoints, consequenceHits, breadthHits);
    }

    private static List<SignalHit> signalHits(List<HeuristicLexicon.Term> signals, List<String> titleTokens,
                                              List<String> excerptTokens) {
        List<SignalHit> hits = new ArrayList<>();
        for (HeuristicLexicon.Term term : signals) {
            boolean inTitle = ReviewText.containsPhrase(titleTokens, term.tokens());
            boolean inExcerpt = ReviewText.containsPhrase(excerptTokens, term.tokens());
            if (!inTitle && !inExcerpt) {
                continue;
            }
            double points = inTitle ? term.weight() : term.weight() * HeuristicLexicon.EXCERPT_SIGNAL_FACTOR;
            hits.add(new SignalHit(term, inTitle, inExcerpt, points));
        }
        return List.copyOf(hits);
    }

    // ------------------------------------------------------------------ subjects

    private List<String> buildSubjects(List<InterestFit> fits, String title, Category category) {
        Map<String, String> chosen = new LinkedHashMap<>();
        fits.stream()
                .filter(fit -> fit.fit() >= MATCHED_FIT_THRESHOLD)
                .sorted(Comparator.comparingDouble(InterestFit::fit).reversed())
                .forEach(fit -> addSubject(chosen, fit.interest()));
        for (EntityCandidate entity : extractEntities(title)) {
            if (chosen.size() >= ReviewResult.MAX_SUBJECTS) {
                break;
            }
            addSubject(chosen, entity.tag());
        }
        if (chosen.isEmpty()) {
            addSubject(chosen, category.label());
        }
        return chosen.values().stream().limit(ReviewResult.MAX_SUBJECTS).toList();
    }

    private static void addSubject(Map<String, String> chosen, String raw) {
        if (chosen.size() >= ReviewResult.MAX_SUBJECTS) {
            return;
        }
        String clean = cleanTag(raw);
        if (clean.isEmpty()) {
            return;
        }
        chosen.putIfAbsent(clean.toLowerCase(Locale.ROOT), clean);
    }

    private static String cleanInterestLabel(String raw) {
        return raw.replaceAll("\\s+", " ").trim();
    }

    private static String cleanTag(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replaceAll("\\s+", " ").trim();
        int start = 0;
        int end = cleaned.length();
        while (start < end && !Character.isLetterOrDigit(cleaned.charAt(start))) {
            start++;
        }
        while (end > start && !Character.isLetterOrDigit(cleaned.charAt(end - 1))) {
            end--;
        }
        cleaned = cleaned.substring(start, end).trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        String truncated = Texts.truncate(cleaned, ReviewResult.MAX_SUBJECT_LENGTH);
        return truncated == null ? "" : truncated;
    }

    private static List<EntityCandidate> extractEntities(String title) {
        if (title == null || title.isBlank()) {
            return List.of();
        }
        List<RawToken> rawTokens = new ArrayList<>();
        Matcher matcher = TITLE_WORD.matcher(title);
        while (matcher.find()) {
            rawTokens.add(new RawToken(matcher.group(), matcher.start(), matcher.end()));
        }
        if (rawTokens.isEmpty()) {
            return List.of();
        }

        boolean titleCase = isTitleCase(rawTokens);
        List<EntityCandidate> candidates = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (int index = 0; index < rawTokens.size(); index++) {
            String token = rawTokens.get(index).text();
            if (isAcronym(token)) {
                addEntity(candidates, seen, token, index);
            }
            if (isCamelCaseBrand(token)) {
                addEntity(candidates, seen, token, index);
            }
        }

        if (!titleCase) {
            int index = 0;
            while (index < rawTokens.size()) {
                if (!isCapitalized(rawTokens.get(index).text())) {
                    index++;
                    continue;
                }
                int runStart = index;
                while (index < rawTokens.size() && isCapitalized(rawTokens.get(index).text())) {
                    index++;
                }
                int runEnd = index;
                int cappedEnd = Math.min(runEnd, runStart + MAX_ENTITY_TOKENS);
                List<String> run = new ArrayList<>();
                for (int i = runStart; i < cappedEnd; i++) {
                    run.add(rawTokens.get(i).text());
                }
                boolean hasStrongToken = run.stream().anyMatch(token -> token.length() >= 2 && !isNonEntity(token));
                boolean hasNonAcronym = run.stream().anyMatch(token -> !isAcronym(token));
                boolean singleShortToken = run.size() == 1 && run.get(0).length() < 2;
                if (!hasStrongToken || !hasNonAcronym || singleShortToken) {
                    continue;
                }
                int substringStart = rawTokens.get(runStart).start();
                int substringEnd = rawTokens.get(cappedEnd - 1).end();
                String rawPhrase = stripPossessive(title.substring(substringStart, substringEnd));
                addEntity(candidates, seen, rawPhrase, runStart);
            }
        }

        candidates.sort(Comparator.comparingInt(EntityCandidate::position));
        return candidates.stream().map(candidate -> new EntityCandidate(cleanTag(stripPossessive(candidate.tag())), candidate.position()))
                .filter(candidate -> !candidate.tag().isEmpty())
                .toList();
    }

    private static void addEntity(List<EntityCandidate> candidates, Set<String> seen, String rawTag, int position) {
        String cleaned = cleanTag(stripPossessive(rawTag));
        if (cleaned.isEmpty()) {
            return;
        }
        if (seen.add(cleaned.toLowerCase(Locale.ROOT))) {
            candidates.add(new EntityCandidate(cleaned, position));
        }
    }

    private static boolean isTitleCase(List<RawToken> rawTokens) {
        int contentTokens = 0;
        int capitalized = 0;
        for (RawToken raw : rawTokens) {
            List<String> normalized = ReviewText.contentTokens(raw.text());
            if (normalized.isEmpty()) {
                continue;
            }
            contentTokens++;
            if (Character.isUpperCase(raw.text().codePointAt(0)) || isCamelCaseBrand(raw.text())) {
                capitalized++;
            }
        }
        return contentTokens >= 3 && (double) capitalized / contentTokens >= 0.8;
    }

    private static boolean isCapitalized(String token) {
        return token != null && !token.isEmpty() && Character.isUpperCase(token.codePointAt(0));
    }

    private static boolean isNonEntity(String token) {
        List<String> normalized = ReviewText.contentTokens(token);
        if (normalized.isEmpty()) {
            return true;
        }
        for (String part : normalized) {
            if (!HeuristicLexicon.NON_ENTITY_WORDS.contains(part)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAcronym(String token) {
        int length = token.length();
        if (length < 2 || length > 6) {
            return false;
        }
        if (!Character.isUpperCase(token.charAt(0))) {
            return false;
        }
        boolean hasLetter = false;
        for (int i = 0; i < length; i++) {
            char c = token.charAt(i);
            if (Character.isLetter(c)) {
                hasLetter = true;
                if (!Character.isUpperCase(c)) {
                    return false;
                }
            } else if (!Character.isDigit(c)) {
                return false;
            }
        }
        return hasLetter && !HeuristicLexicon.ACRONYM_STOPWORDS.contains(token);
    }

    private static boolean isCamelCaseBrand(String token) {
        int length = token.length();
        if (length < 2 || !Character.isLowerCase(token.charAt(0))) {
            return false;
        }
        for (int i = 1; i < length; i++) {
            char c = token.charAt(i);
            if (Character.isUpperCase(c)) {
                return true;
            }
            if (!Character.isLetterOrDigit(c) && c != '\'' && c != '\u2019') {
                return false;
            }
        }
        return false;
    }

    private static String stripPossessive(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceFirst("(?i)['\u2019]s$", "");
    }

    // ---------------------------------------------------------- summary/rationale

    private static String buildSummary(Category category, CategorySignal categorySignal, List<InterestFit> fits,
                                       Relevance relevance, Impact impact) {
        List<InterestFit> matched = matched(fits);
        List<InterestFit> partial = partial(fits);

        StringBuilder summary = new StringBuilder("Heuristic baseline review (no LLM used). ");
        summary.append("Category ").append(category.label());
        if (categorySignal.keywordBacked()) {
            summary.append(" from keyword signals");
        } else {
            summary.append(" because no category keyword signal was strong enough");
        }
        summary.append(". ");

        if (matched.isEmpty() && partial.isEmpty()) {
            summary.append("Relevance ").append(relevance.score()).append("/100: no profile interest matched");
            if (fits.isEmpty()) {
                summary.append(" (no interests configured)");
            }
        } else {
            summary.append("Relevance ").append(relevance.score()).append("/100: ");
            if (!matched.isEmpty()) {
                summary.append("matches ").append(joinNames(interestNames(matched), 200));
                if (!partial.isEmpty()) {
                    summary.append("; partial ").append(joinNames(interestNames(partial), 120));
                }
            } else {
                summary.append("only partial matches ").append(joinNames(interestNames(partial), 200));
            }
        }
        summary.append(". ");

        summary.append("Impact ").append(impact.score()).append("/100 (").append(impactLabel(impact.score())).append("): ");
        if (impact.consequenceHits().isEmpty() && impact.breadthHits().isEmpty()) {
            summary.append("no high-consequence or breadth signals detected");
        } else {
            if (!impact.consequenceHits().isEmpty()) {
                summary.append("consequence signals ").append(joinNames(signalNames(impact.consequenceHits()), 180));
            }
            if (!impact.breadthHits().isEmpty()) {
                if (!impact.consequenceHits().isEmpty()) {
                    summary.append("; ");
                }
                summary.append("breadth signals ").append(joinNames(signalNames(impact.breadthHits()), 140));
            }
        }
        summary.append(". Scores come from transparent keyword and overlap rules, not an LLM.");
        return Texts.truncate(summary.toString(), ReviewResult.MAX_SUMMARY_LENGTH);
    }

    private static String buildRelevanceRationale(List<InterestFit> fits, Relevance relevance) {
        String formula = "Formula: round(100 x (0.75 x best fit " + fitLabel(relevance.bestFit())
                + " + 0.25 x extra fit " + fitLabel(relevance.extraFit()) + ")) = " + relevance.score() + ".";
        if (fits.isEmpty()) {
            return "No profile interests were available, so relevance defaults to 0/100. " + formula;
        }
        List<String> matchedLabels = matched(fits).stream()
                .map(fit -> fit.interest() + " (fit " + fitLabel(fit.fit()) + ")")
                .toList();
        List<String> partialLabels = partial(fits).stream()
                .map(fit -> fit.interest() + " (fit " + fitLabel(fit.fit()) + ")")
                .toList();
        List<String> missingNames = fits.stream()
                .filter(fit -> fit.fit() == 0.0)
                .map(InterestFit::interest)
                .toList();
        StringBuilder rationale = new StringBuilder();
        rationale.append("Matched interests: ").append(joinNames(matchedLabels, 280)).append(". ");
        rationale.append("Partial matches: ").append(joinNames(partialLabels, 180)).append(". ");
        rationale.append("Missing interests: ").append(joinNames(missingNames, 300)).append(". ");
        rationale.append(formula);
        return Texts.truncate(rationale.toString(), ReviewResult.MAX_RATIONALE_LENGTH);
    }

    private static String buildImpactRationale(Category category, Impact impact) {
        StringBuilder rationale = new StringBuilder();
        rationale.append("Impact ").append(impact.score()).append("/100 (").append(impactLabel(impact.score())).append("). ");
        rationale.append("Formula: category baseline ").append(impact.baseline()).append(" (").append(category.label()).append(")")
                .append(" + consequence signals ").append(formatPoints(impact.consequencePoints()))
                .append(" (cap ").append(formatPoints(HeuristicLexicon.CONSEQUENCE_CAP)).append(")")
                .append(" + breadth signals ").append(formatPoints(impact.breadthPoints()))
                .append(" (cap ").append(formatPoints(HeuristicLexicon.BREADTH_CAP)).append("). ");
        rationale.append("Detected consequence signals: ")
                .append(impact.consequenceHits().isEmpty() ? "none" : formatSignalHits(impact.consequenceHits(), 320))
                .append(". ");
        rationale.append("Detected breadth signals: ")
                .append(impact.breadthHits().isEmpty() ? "none" : formatSignalHits(impact.breadthHits(), 160))
                .append(". ");
        rationale.append("Rule: a term counts full weight in the title and half weight when it appears only in the excerpt.");
        return Texts.truncate(rationale.toString(), ReviewResult.MAX_RATIONALE_LENGTH);
    }

    private static List<InterestFit> matched(List<InterestFit> fits) {
        return fits.stream()
                .filter(fit -> fit.fit() >= MATCHED_FIT_THRESHOLD)
                .sorted(Comparator.comparingDouble(InterestFit::fit).reversed())
                .toList();
    }

    private static List<InterestFit> partial(List<InterestFit> fits) {
        return fits.stream()
                .filter(fit -> fit.fit() > 0.0 && fit.fit() < MATCHED_FIT_THRESHOLD)
                .sorted(Comparator.comparingDouble(InterestFit::fit).reversed())
                .toList();
    }

    private static List<String> interestNames(List<InterestFit> fits) {
        return fits.stream().map(InterestFit::interest).toList();
    }

    private static List<String> signalNames(List<SignalHit> hits) {
        return hits.stream().map(hit -> hit.term().display()).toList();
    }

    private static String formatSignalHits(List<SignalHit> hits, int budget) {
        List<String> labels = hits.stream()
                .map(hit -> hit.term().display() + " (+" + formatPoints(hit.points()) + (hit.inTitle() ? "" : ", excerpt") + ")")
                .toList();
        return joinNames(labels, budget);
    }

    /**
     * Joins names within a character budget. When not everything fits, appends
     * " (+N more)" so the rationale never exceeds the {@link ReviewResult} limit and
     * never silently drops names.
     */
    private static String joinNames(List<String> names, int maxChars) {
        if (names == null || names.isEmpty()) {
            return "none";
        }
        StringBuilder joined = new StringBuilder();
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            int remainingAfter = names.size() - index - 1;
            String omittedSuffix = remainingAfter > 0 ? " (+" + remainingAfter + " more)" : "";
            String separator = joined.length() == 0 ? "" : ", ";
            if (joined.length() + separator.length() + name.length() + omittedSuffix.length() > maxChars) {
                if (joined.length() == 0) {
                    return Texts.truncate(name, maxChars);
                }
                joined.append(" (+").append(names.size() - index).append(" more)");
                break;
            }
            joined.append(separator).append(name);
        }
        return joined.toString();
    }

    private static String impactLabel(int impact) {
        if (impact >= IMPACT_HIGH_THRESHOLD) {
            return "high";
        }
        if (impact >= IMPACT_MODERATE_THRESHOLD) {
            return "moderate";
        }
        return "low";
    }

    private static String fitLabel(double fit) {
        return String.format(Locale.ROOT, "%.2f", fit);
    }

    private static String formatPoints(double points) {
        if (points == Math.rint(points)) {
            return String.valueOf((long) points);
        }
        return String.format(Locale.ROOT, "%.1f", points);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // -------------------------------------------------------------------- records

    private record CategorySignal(Category category, int score, boolean keywordBacked) {
    }

    private record InterestFit(String interest, double fit, int order) {
    }

    private record Relevance(int score, double bestFit, double extraFit) {
    }

    private record SignalHit(HeuristicLexicon.Term term, boolean inTitle, boolean inExcerpt, double points) {
    }

    private record Impact(int score, int baseline, double consequencePoints, double breadthPoints,
                          List<SignalHit> consequenceHits, List<SignalHit> breadthHits) {
    }

    private record RawToken(String text, int start, int end) {
    }

    private record EntityCandidate(String tag, int position) {
    }
}
