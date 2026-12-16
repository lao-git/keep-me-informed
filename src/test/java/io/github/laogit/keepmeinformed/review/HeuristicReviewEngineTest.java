package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class HeuristicReviewEngineTest {

    private static final Instant PUBLISHED = Instant.parse("2026-03-10T08:30:00Z");
    private final HeuristicReviewEngine engine = new HeuristicReviewEngine();

    private static ReviewInput input(String title, String excerpt, String... interests) {
        return input(title, excerpt, List.of(interests));
    }

    private static ReviewInput input(String title, String excerpt, List<String> interests) {
        return new ReviewInput(title, "Example Source", "https://example.test/story", "Reporter",
                excerpt, PUBLISHED, interests);
    }

    private static ReviewResult review(String title, String excerpt, String... interests) {
        return new HeuristicReviewEngine().review(input(title, excerpt, interests));
    }

    // ------------------------------------------------------------------ category

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @MethodSource("categoryCases")
    void assignsCategoryFromTitleKeywords(String title, Category expected) {
        ReviewResult result = review(title, "", "artificial intelligence", "world affairs");

        assertThat(result.category()).isEqualTo(expected);
    }

    static Stream<Arguments> categoryCases() {
        return Stream.of(
                Arguments.of("War erupts as thousands killed in global crisis", Category.WORLD),
                Arguments.of("Parliament passes new election law", Category.POLITICS),
                Arguments.of("Central bank raises interest rates to fight inflation", Category.BUSINESS),
                Arguments.of("Artificial intelligence startup raises funding to build new chip", Category.TECHNOLOGY),
                Arguments.of("Scientists discover new exoplanet with telescope", Category.SCIENCE),
                Arguments.of("New vaccine shows promise in clinical trial", Category.HEALTH),
                Arguments.of("Wildfires rage as drought deepens across region", Category.CLIMATE),
                Arguments.of("Film festival opens with new movie and music", Category.CULTURE),
                Arguments.of("Team wins championship match", Category.SPORTS),
                Arguments.of("Viral video shows unusual weather phenomenon", Category.OTHER)
        );
    }

    @Test
    void fallsBackToOtherWhenNoKeywordSignalIsStrongEnough() {
        ReviewResult noSignal = review("Local bakery wins prize", "");
        ReviewResult weakExcerptOnly = review("Local bakery wins prize", "The new law was discussed.");

        assertThat(noSignal.category()).isEqualTo(Category.OTHER);
        assertThat(weakExcerptOnly.category()).isEqualTo(Category.OTHER);
        assertThat(noSignal.summary()).contains("no category keyword signal was strong enough");
    }

    @Test
    void titleKeywordOutweighsExcerptKeyword() {
        ReviewResult businessTitle = review("Markets rally", "Parliament passes election law");
        ReviewResult politicsTitle = review("Election results are in", "Markets rally");

        assertThat(businessTitle.category()).isEqualTo(Category.BUSINESS);
        assertThat(politicsTitle.category()).isEqualTo(Category.POLITICS);
    }

    @Test
    void aTitleKeywordBeatsAHeavierExcerptKeyword() {
        // "market" has weight 2 in BUSINESS and appears in the title (6 points);
        // "sanction" has weight 2 in WORLD and appears only in the excerpt (2 points).
        ReviewResult result = review("Markets rally", "New sanctions announced");

        assertThat(result.category()).isEqualTo(Category.BUSINESS);
    }

    // ----------------------------------------------------------------- relevance

    @Test
    void storyMatchingProfileInterestsScoresClearlyHigherThanUnrelatedStory() {
        List<String> interests = List.of("artificial intelligence", "world affairs");
        ReviewResult relevant = engine.review(input("Artificial intelligence chip breakthrough", "", interests));
        ReviewResult unrelated = engine.review(input("Local bakery wins prize", "", interests));

        assertThat(relevant.relevance()).isEqualTo(75);
        assertThat(unrelated.relevance()).isZero();
        assertThat(relevant.relevance()).isGreaterThan(unrelated.relevance() + 40);
    }

    @Test
    void titleMatchScoresHigherThanExcerptOnlyMatch() {
        List<String> interests = List.of("world affairs");
        ReviewResult inTitle = engine.review(input("World affairs summit opens", "Diplomats gather.", interests));
        ReviewResult inExcerpt = engine.review(input("Diplomats gather in Vienna",
                "The meeting focused on world affairs and trade.", interests));

        assertThat(inTitle.relevance()).isEqualTo(75);
        assertThat(inExcerpt.relevance()).isEqualTo(38);
        assertThat(inTitle.relevance()).isGreaterThan(inExcerpt.relevance());
    }

    @Test
    void titleTokensWeighTwiceAsMuchAsExcerptOnlyTokens() {
        List<String> interests = List.of("artificial intelligence strategy");
        // One of three interest tokens in the title only: 2 / (2 * 3) = 0.333 -> 25.
        ReviewResult titleOnly = engine.review(input("Artificial report", "", interests));
        // The same single token only in the excerpt: 1 / (2 * 3) = 0.167 -> 13.
        ReviewResult excerptOnly = engine.review(input("New report", "Artificial", interests));

        assertThat(titleOnly.relevance()).isEqualTo(25);
        assertThat(excerptOnly.relevance()).isEqualTo(13);
        assertThat(titleOnly.relevance()).isGreaterThan(excerptOnly.relevance());
    }

    @Test
    void matchingTwoInterestsFullyScoresOneHundred() {
        ReviewResult result = engine.review(input("Artificial intelligence and world affairs summit", "",
                "artificial intelligence", "world affairs"));

        assertThat(result.relevance()).isEqualTo(100);
    }

    @Test
    void partialAndMissingInterestsAreNamedInTheRationale() {
        List<String> interests = List.of("global climate policy", "sports");
        ReviewResult result = engine.review(input("New climate report", "", interests));

        // "climate" is one of three interest tokens, in the title: 2 / 6 = 0.333 -> 25.
        assertThat(result.relevance()).isEqualTo(25);
        assertThat(result.relevanceRationale())
                .contains("Matched interests: none")
                .contains("Partial matches: global climate policy (fit 0.33)")
                .contains("Missing interests: sports")
                .contains("0.75 x best fit 0.33")
                .contains("= 25");
    }

    @Test
    void matchedAndMissingInterestsAreNamedInTheRationale() {
        List<String> interests = List.of("artificial intelligence", "world affairs", "sports");
        ReviewResult result = engine.review(input("Artificial intelligence chip breakthrough", "", interests));

        assertThat(result.relevanceRationale())
                .contains("Matched interests: artificial intelligence (fit 1.00)")
                .contains("Partial matches: none")
                .contains("Missing interests: world affairs, sports")
                .contains("= 75");
    }

    @Test
    void aliasPhrasesLetCommonShorthandMatchAnInterest() {
        ReviewResult ai = engine.review(input("AI chip race heats up", "New models arrive.", "artificial intelligence"));
        ReviewResult publicHealth = engine.review(input("Public health warning issued", "", "science and health"));
        ReviewResult unrelated = engine.review(input("Local bakery wins prize", "", "artificial intelligence"));

        assertThat(ai.relevance()).isEqualTo(75);
        assertThat(publicHealth.relevance()).isEqualTo(75);
        assertThat(unrelated.relevance()).isZero();
        assertThat(ai.subjects()).contains("artificial intelligence");
    }

    @Test
    void aliasPhrasesCoverCommonShorthandForTheDefaultProfileInterests() {
        ReviewResult worldWar = engine.review(input("War erupts in border region", "", "world affairs"));
        ReviewResult worldSummit = engine.review(input("Leaders gather for climate summit", "", "world affairs"));
        ReviewResult businessRates = engine.review(input("Federal Reserve holds interest rates steady", "",
                "business and markets"));
        ReviewResult scienceScientist = engine.review(input("Scientists discover new exoplanet", "",
                "science and health"));
        ReviewResult techPolicy = engine.review(input("Regulators weigh antitrust action against platforms", "",
                "technology policy"));

        assertThat(worldWar.relevance()).isEqualTo(75);
        assertThat(worldSummit.relevance()).isEqualTo(75);
        assertThat(businessRates.relevance()).isEqualTo(75);
        assertThat(scienceScientist.relevance()).isEqualTo(75);
        assertThat(techPolicy.relevance()).isEqualTo(75);
    }

    @Test
    void noInterestsConfiguredProducesZeroRelevanceAndExplainsWhy() {
        ReviewResult result = engine.review(new ReviewInput("Markets rally", "Source", "https://example.test/a",
                null, "", PUBLISHED, List.of()));

        assertThat(result.relevance()).isZero();
        assertThat(result.relevanceRationale()).contains("No profile interests were available");
        assertThat(result.subjects()).isNotEmpty();
    }

    // ------------------------------------------------------------------- impact

    @Test
    void highConsequenceWordingScoresClearlyAboveRoutineWording() {
        ReviewResult high = engine.review(input(
                "War erupts as thousands killed in global crisis", "",
                "artificial intelligence", "world affairs"));
        ReviewResult routine = engine.review(input("Company reports quarterly earnings", "Steady quarter.",
                "artificial intelligence", "world affairs"));

        // WORLD baseline 36 + war 12 + killed 11 + crisis 9 + global 6 + thousands 3 = 77.
        assertThat(high.impact()).isEqualTo(77);
        // BUSINESS baseline 30 and no consequence or breadth signals.
        assertThat(routine.impact()).isEqualTo(30);
        assertThat(high.impact()).isGreaterThan(routine.impact() + 30);
        assertThat(high.impactRationale())
                .contains("category baseline 36 (World)")
                .contains("war (+12)")
                .contains("killed (+11)")
                .contains("crisis (+9)")
                .contains("global (+6)")
                .contains("thousands (+3)")
                .contains("Impact 77/100 (high)");
        assertThat(routine.impactRationale())
                .contains("Detected consequence signals: none")
                .contains("Detected breadth signals: none")
                .contains("Impact 30/100 (low)");
        assertThat(routine.summary()).contains("no high-consequence or breadth signals detected");
    }

    @Test
    void routineSportsStoryHasLowImpact() {
        ReviewResult result = engine.review(input("Local team wins match", "", "sports"));

        assertThat(result.category()).isEqualTo(Category.SPORTS);
        assertThat(result.impact()).isEqualTo(16);
    }

    @Test
    void signalInTitleCountsFullWeightAndSignalInExcerptCountsHalfWeight() {
        ReviewResult inTitle = engine.review(input("Technology firm reports data breach", ""));
        ReviewResult inExcerpt = engine.review(input("Technology firm reports security incident",
                "The data breach exposed users."));

        // TECHNOLOGY baseline 28 + breach in title 12 = 40.
        assertThat(inTitle.impact()).isEqualTo(40);
        // TECHNOLOGY baseline 28 + breach excerpt-only 6 = 34.
        assertThat(inExcerpt.impact()).isEqualTo(34);
        assertThat(inTitle.impact()).isGreaterThan(inExcerpt.impact());
        assertThat(inExcerpt.impactRationale()).contains("breach (+6, excerpt)");
        assertThat(inTitle.impactRationale()).contains("breach (+12)");
    }

    @Test
    void breadthTermsIncreaseImpactAndAreListed() {
        ReviewResult local = engine.review(input("Data breach exposes users", ""));
        ReviewResult broad = engine.review(input("Global data breach exposes millions of users", ""));

        // TECHNOLOGY baseline 28 + breach 12 = 40.
        assertThat(local.impact()).isEqualTo(40);
        // TECHNOLOGY baseline 28 + breach 12 + global 6 + millions 5 = 51.
        assertThat(broad.impact()).isEqualTo(51);
        assertThat(broad.impactRationale()).contains("global (+6)").contains("millions (+5)");
        assertThat(broad.impact()).isGreaterThan(local.impact());
    }

    @Test
    void consequenceAndBreadthContributionsAreCappedAtFortyFiveAndFifteen() {
        ReviewResult result = engine.review(input(
                "War invasion airstrike killed disaster crisis sanctions election regulation breach bankruptcy outbreak "
                        + "global millions worldwide nationwide",
                ""));

        assertThat(result.category()).isEqualTo(Category.WORLD);
        // 36 baseline + 45 consequence cap + 15 breadth cap = 96.
        assertThat(result.impact()).isEqualTo(96);
        assertThat(result.impact()).isLessThanOrEqualTo(100);
        assertThat(result.impactRationale())
                .contains("consequence signals 45 (cap 45)")
                .contains("breadth signals 15 (cap 15)");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("requiredConsequenceSignals")
    void everyRequiredHighConsequenceSignalRaisesImpactAboveRoutine(String title, String expectedSignal) {
        ReviewResult routine = engine.review(input("Local bakery wins prize", ""));
        ReviewResult result = engine.review(input(title, ""));

        assertThat(result.impact()).isGreaterThan(routine.impact() + 10);
        assertThat(result.impact()).isGreaterThanOrEqualTo(34);
        assertThat(result.impactRationale()).contains(expectedSignal + " (+");
        assertThat(result.category()).isNotEqualTo(Category.OTHER);
    }

    static Stream<Arguments> requiredConsequenceSignals() {
        return Stream.of(
                Arguments.of("War continues", "war"),
                Arguments.of("Three killed in attack", "killed"),
                Arguments.of("Disaster declared", "disaster"),
                Arguments.of("Crisis deepens", "crisis"),
                Arguments.of("New sanctions announced", "sanctions"),
                Arguments.of("Election results announced", "election"),
                Arguments.of("New regulation announced", "regulation"),
                Arguments.of("New breach reported", "breach"),
                Arguments.of("New bankruptcy filing", "bankruptcy"),
                Arguments.of("Rate decision announced", "rate decision"),
                Arguments.of("New breakthrough announced", "breakthrough"),
                Arguments.of("New outbreak reported", "outbreak")
        );
    }

    // ----------------------------------------------------------------- subjects

    @Test
    void matchedProfileInterestsComeFirstInFitOrderThenProfileOrder() {
        ReviewResult result = engine.review(input("Artificial intelligence and world affairs in focus", "",
                "world affairs", "artificial intelligence"));

        assertThat(result.subjects()).containsExactly("world affairs", "artificial intelligence");
    }

    @Test
    void properNounsAndAcronymsAreMinedFromTheTitle() {
        ReviewResult withAcronyms = engine.review(input("Apple unveils new AI chip at WWDC", "", "sports"));
        ReviewResult camelCase = engine.review(input("Apple unveils new iPhone", "", "sports"));
        ReviewResult titleCase = engine.review(input("Global Leaders Meet To Discuss Climate", "", "sports"));

        assertThat(withAcronyms.subjects()).containsExactly("Apple", "AI", "WWDC");
        assertThat(camelCase.subjects()).containsExactly("Apple", "iPhone");
        // Title-case headlines only contribute acronyms; this one has none, so the
        // category label is the fallback subject.
        assertThat(titleCase.subjects()).containsExactly("Climate");
    }

    @Test
    void commonHeadlineWordsAreNotMistakenForEntitiesOrInterestMatches() {
        ReviewResult massive = engine.review(input("Massive data breach exposes millions of users", "", "sports"));
        ReviewResult quake = engine.review(input("Earthquake strikes Japan, killing dozens", "", "sports"));
        ReviewResult dataCenters = engine.review(input("Apple unveils new AI chip for data centers", "",
                "artificial intelligence", "technology policy"));

        assertThat(massive.subjects()).containsExactly("Technology");
        assertThat(quake.subjects()).containsExactly("Japan");
        // "data centers" must not be treated as a match for the "data privacy" shorthand
        // of technology policy; only artificial intelligence is a real match here.
        assertThat(dataCenters.relevance()).isEqualTo(75);
        assertThat(dataCenters.subjects()).containsExactly("artificial intelligence", "Apple", "AI");
    }

    @Test
    void matchedInterestsAreFollowedByTitleEntities() {
        ReviewResult result = engine.review(input("European Union approves new AI regulation", "",
                "artificial intelligence", "technology policy"));

        assertThat(result.subjects()).containsExactly(
                "artificial intelligence", "technology policy", "European Union", "AI");
    }

    @Test
    void categoryLabelIsTheFallbackSubject() {
        ReviewResult business = engine.review(input("Company reports quarterly earnings", "", "sports"));
        ReviewResult other = engine.review(input("Local bakery wins prize", "", "sports"));

        assertThat(business.subjects()).containsExactly("Business");
        assertThat(other.subjects()).containsExactly("Other");
    }

    @Test
    void subjectsAreCappedAtFiveAndDeduplicatedCaseInsensitively() {
        List<String> interests = List.of("artificial intelligence", "world affairs", "sports", "music",
                "finance", "health", "climate", "software engineering");
        ReviewResult manyInterests = engine.review(input(
                "Artificial intelligence world affairs sports music finance health climate software engineering", "",
                interests));
        ReviewResult manyEntities = engine.review(input(
                "Apple and Google and Microsoft and Amazon and Meta and Nvidia launch new AI chips for consumers", "",
                "sports"));
        ReviewResult duplicate = engine.review(input("AI update", "", "AI"));

        assertThat(manyInterests.subjects()).hasSize(5);
        assertThat(manyInterests.subjects()).containsExactly(
                "artificial intelligence", "world affairs", "sports", "music", "finance");
        assertThat(manyEntities.subjects()).hasSize(5);
        assertThat(manyEntities.subjects()).containsExactly("Apple", "Google", "Microsoft", "Amazon", "Meta");
        assertThat(duplicate.subjects()).containsExactly("AI");
    }

    @Test
    void subjectsAreAlwaysNonBlankUniqueAndBounded() {
        String longToken = "x".repeat(120);
        ReviewResult longInterest = engine.review(input(longToken, "", longToken));
        ReviewResult blankTitle = engine.review(new ReviewInput("", "Source", "https://example.test/a",
                null, "", PUBLISHED, List.of("sports")));

        assertThat(longInterest.subjects()).hasSize(1);
        assertThat(longInterest.subjects().getFirst()).hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUBJECT_LENGTH);
        for (String subject : longInterest.subjects()) {
            assertThat(subject).isNotBlank().hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUBJECT_LENGTH);
        }
        assertThat(blankTitle.subjects()).containsExactly("Other");
    }

    // -------------------------------------------- summary, priority, determinism

    @Test
    void resultIsHonestAboutBeingAHeuristicAndNeverInventsAnLlm() {
        ReviewResult result = engine.review(input("Artificial intelligence chip breakthrough", "",
                "artificial intelligence"));

        assertThat(result.engine()).isEqualTo(ReviewEngineType.HEURISTIC);
        assertThat(result.model()).isNull();
        assertThat(result.summary())
                .startsWith("Heuristic baseline review (no LLM used)")
                .contains("not an LLM");
        assertThat(result.summary()).hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUMMARY_LENGTH);
        assertThat(result.relevanceRationale()).isNotBlank().hasSizeLessThanOrEqualTo(ReviewResult.MAX_RATIONALE_LENGTH);
        assertThat(result.impactRationale()).isNotBlank().hasSizeLessThanOrEqualTo(ReviewResult.MAX_RATIONALE_LENGTH);
    }

    @Test
    void priorityIsRoundOfTheAverageOfRelevanceAndImpact() {
        ReviewResult result = engine.review(input("Artificial intelligence chip breakthrough", "",
                "artificial intelligence"));
        // relevance 75, impact 36 (TECHNOLOGY 28 + breakthrough 8) -> (75 + 36 + 1) / 2 = 56.
        assertThat(result.relevance()).isEqualTo(75);
        assertThat(result.impact()).isEqualTo(36);
        assertThat(result.priority()).isEqualTo(56);
        assertThat(result.priority()).isEqualTo((result.relevance() + result.impact() + 1) / 2);
        assertThat(result.priority()).isEqualTo(Math.round(0.5 * result.relevance() + 0.5 * result.impact()));
    }

    @Test
    void repeatedCallsAndFreshInstancesProduceEqualResults() {
        ReviewInput input = input("European Union approves new AI regulation",
                "The rules cover high-risk systems and data breach reporting.",
                "artificial intelligence", "technology policy", "world affairs");

        ReviewResult first = engine.review(input);
        ReviewResult second = engine.review(input);
        ReviewResult fromOtherInstance = new HeuristicReviewEngine().review(input);

        assertThat(first).isEqualTo(second).isEqualTo(fromOtherInstance);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
        assertThat(first.subjects()).isEqualTo(second.subjects());
        assertThat(first.summary()).isEqualTo(second.summary());
        assertThat(first.relevanceRationale()).isEqualTo(second.relevanceRationale());
        assertThat(first.impactRationale()).isEqualTo(second.impactRationale());
    }

    @Test
    void scoresAlwaysStayWithinZeroToHundred() {
        List<String> interests = List.of("artificial intelligence", "world affairs", "sports");
        List<String> titles = List.of(
                "",
                "Local bakery wins prize",
                "Global war crisis disaster killed millions",
                "Artificial intelligence world affairs sports music finance health climate",
                "A".repeat(1000));
        for (String title : titles) {
            ReviewResult result = engine.review(input(title, "A".repeat(4000), interests));
            assertThat(result.relevance()).isBetween(0, 100);
            assertThat(result.impact()).isBetween(0, 100);
            assertThat(result.priority()).isBetween(0, 100);
            assertThat(result.subjects()).isNotEmpty().hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUBJECTS);
            assertThat(result.summary()).isNotBlank().hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUMMARY_LENGTH);
            assertThat(result.relevanceRationale()).isNotBlank().hasSizeLessThanOrEqualTo(ReviewResult.MAX_RATIONALE_LENGTH);
            assertThat(result.impactRationale()).isNotBlank().hasSizeLessThanOrEqualTo(ReviewResult.MAX_RATIONALE_LENGTH);
        }
    }

    @Test
    void veryLongProfilesAndTitlesStillProduceBoundedResults() {
        List<String> twentyInterests = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twentyInterests.add(String.format(Locale.ROOT, "topic%02d", i) + "abcdefghij");
        }
        String title = String.join(" ", twentyInterests);
        ReviewResult matched = engine.review(input(title, "", twentyInterests));

        assertThat(matched.subjects()).hasSize(5);
        assertThat(matched.relevance()).isEqualTo(100);
        assertThat(matched.relevanceRationale()).hasSizeLessThanOrEqualTo(ReviewResult.MAX_RATIONALE_LENGTH);
        assertThat(matched.summary()).hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUMMARY_LENGTH);

        List<String> longMissing = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            longMissing.add(String.format(Locale.ROOT, "unmatched-interest-%02d-", i) + "z".repeat(30));
        }
        ReviewResult unmatched = engine.review(input("Local bakery wins prize", "", longMissing));

        assertThat(unmatched.relevance()).isZero();
        assertThat(unmatched.relevanceRationale())
                .contains("Missing interests:")
                .hasSizeLessThanOrEqualTo(ReviewResult.MAX_RATIONALE_LENGTH);
        assertThat(unmatched.summary()).hasSizeLessThanOrEqualTo(ReviewResult.MAX_SUMMARY_LENGTH);
        assertThat(unmatched.subjects()).isNotEmpty();
    }
}
