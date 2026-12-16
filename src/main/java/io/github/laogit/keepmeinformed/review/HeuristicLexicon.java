package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.domain.Category;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fixed, human-readable lexicons used by {@link HeuristicReviewEngine}. Every list is
 * static and ordered, so the heuristic produces the same verdict for the same input.
 * Terms are written in their display form and normalized once at class-load time with
 * {@link ReviewText#contentTokens(String)}; terms are matched as whole tokens (or
 * contiguous token phrases), never as raw substrings.
 */
final class HeuristicLexicon {

    /** A keyword or signal: display text, normalized content tokens and an integer weight. */
    record Term(String display, List<String> tokens, int weight) {
    }

    /** Category keyword weights: title matches count triple, excerpt matches count once. */
    static final int CATEGORY_TITLE_POINTS = 3;
    static final int CATEGORY_EXCERPT_POINTS = 1;
    /** Minimum winning category score; below this the story is OTHER. */
    static final int CATEGORY_MIN_SCORE = 2;

    /** Impact calculation caps and excerpt discount, see {@link HeuristicReviewEngine}. */
    static final double CONSEQUENCE_CAP = 45.0;
    static final double BREADTH_CAP = 15.0;
    static final double EXCERPT_SIGNAL_FACTOR = 0.5;

    private static final Map<Category, List<Term>> CATEGORY_TERMS = buildCategoryTerms();
    private static final Map<Category, Integer> CATEGORY_BASELINES = buildBaselines();
    private static final List<Term> CONSEQUENCE_SIGNALS = List.of(
            term("war", 12), term("invasion", 12), term("invade", 10), term("airstrike", 11),
            term("air strike", 11), term("missile", 9), term("killed", 11), term("killing", 10),
            term("kill", 10), term("deaths", 9), term("dead", 9), term("fatalities", 10),
            term("casualties", 10), term("attack", 10), term("terror", 10), term("terrorism", 10),
            term("terrorist", 10), term("bombing", 10), term("explosion", 10), term("blast", 9),
            term("shooting", 9), term("assassination", 11), term("genocide", 12), term("famine", 10),
            term("hostage", 9), term("disaster", 12), term("catastrophe", 11), term("devastating", 8),
            term("tragedy", 7), term("crisis", 9), term("emergency", 8), term("earthquake", 10),
            term("tsunami", 10), term("hurricane", 9), term("typhoon", 9), term("wildfire", 8),
            term("flood", 8), term("drought", 7), term("heatwave", 7), term("heat wave", 7),
            term("storm", 5), term("collapse", 9), term("meltdown", 9), term("evacuation", 8),
            term("shutdown", 7), term("lockdown", 8), term("curfew", 6), term("blackout", 8),
            term("outage", 7), term("sanctions", 9), term("embargo", 8), term("blockade", 8),
            term("coup", 11), term("martial law", 10), term("election", 9), term("referendum", 7),
            term("impeachment", 8), term("regulation", 8), term("antitrust", 6), term("verdict", 5),
            term("indictment", 6), term("executive order", 7), term("resign", 5), term("crackdown", 6),
            term("protest", 5), term("unrest", 6), term("riot", 7), term("clash", 7), term("breach", 12),
            term("leak", 5), term("ransomware", 9), term("malware", 7), term("cyberattack", 9),
            term("vulnerability", 7), term("zero-day", 9), term("bankruptcy", 12), term("bankrupt", 10),
            term("bailout", 8), term("recession", 8), term("inflation", 5), term("deflation", 6),
            term("tariffs", 6), term("trade war", 7), term("profit warning", 7), term("downgrade", 6),
            term("layoffs", 6), term("rate decision", 10), term("rate hike", 10), term("rate cut", 9),
            term("breakthrough", 8), term("outbreak", 11), term("pandemic", 11), term("epidemic", 9),
            term("merger", 5), term("acquisition", 5), term("recall", 6), term("shortage", 6),
            term("crash", 9), term("oil spill", 8), term("stimulus", 6),
            term("treaty", 5), term("unprecedented", 5), term("historic", 4), term("landmark", 5),
            term("ban", 4), term("penalty", 5), term("investigation", 4)
    );
    private static final List<Term> BREADTH_SIGNALS = List.of(
            term("global", 6), term("globally", 6), term("worldwide", 6), term("nationwide", 5),
            term("countrywide", 5), term("national", 3), term("international", 3),
            term("across the country", 5), term("across the nation", 5), term("entire country", 5),
            term("across the world", 6), term("around the world", 6), term("around the globe", 6),
            term("across the globe", 6), term("millions", 5), term("thousands", 3),
            term("hundreds", 3), term("dozens", 2),
            term("widespread", 5), term("multiple countries", 4), term("continent", 4),
            term("across europe", 4), term("across asia", 4), term("across africa", 4),
            term("across the united states", 5), term("across america", 4), term("across the region", 3)
    );

    /**
     * Shorthand phrases that count as an alternate phrase for a profile interest. Keys
     * are the natural interest names below, normalised to content tokens at class load
     * (so "world affairs" is stored as "world affair"). This is a small, fixed table on
     * purpose: it lets common newsroom shorthand such as "AI", "central bank" or
     * "public health" match without pretending to be semantic search.
     */
    private static final Map<String, List<String>> INTEREST_ALIASES = buildAliases();

    /**
     * Words that never make a good standalone subject tag. Used when mining proper
     * nouns from sentence-case titles: capitalized headline starters and common nouns
     * ("Global", "Markets", "Company", "Study") are skipped, while "Apple", "OpenAI",
     * "European Union" or "New York" survive because at least one token is not listed.
     */
    static final Set<String> NON_ENTITY_WORDS = buildNonEntityWords();

    /** Common all-caps words that are not acronyms worth listing as subjects. */
    static final Set<String> ACRONYM_STOPWORDS = Set.of(
            "THE", "AND", "FOR", "BUT", "NOT", "YOU", "ALL", "ARE", "WAS", "HAS", "HAD",
            "WILL", "WITH", "FROM", "THIS", "THAT", "ITS", "NEW", "SAYS", "AFTER", "OVER",
            "INTO", "AMID", "OUT", "OFF", "ON", "IN", "AT", "TO", "OF", "BY", "AS", "IS",
            "IT", "OR", "IF", "SO", "UP", "NO", "DO", "GO", "WE", "HE", "MY", "ME", "BE",
            "AM", "AN", "A", "I", "MAY", "PM", "VS", "VIA", "PER", "YET", "NOW",
            "HOW", "WHY", "WHAT", "WHEN", "WHERE", "MORE", "MOST", "LESS", "THAN"
    );

    private HeuristicLexicon() {
    }

    static List<Term> categoryTerms(Category category) {
        return CATEGORY_TERMS.getOrDefault(category, List.of());
    }

    static int baseline(Category category) {
        return CATEGORY_BASELINES.getOrDefault(category, 16);
    }

    static List<Term> consequenceSignals() {
        return CONSEQUENCE_SIGNALS;
    }

    static List<Term> breadthSignals() {
        return BREADTH_SIGNALS;
    }

    static List<String> aliasesFor(List<String> interestContentTokens) {
        if (interestContentTokens == null || interestContentTokens.isEmpty()) {
            return List.of();
        }
        return INTEREST_ALIASES.getOrDefault(String.join(" ", interestContentTokens), List.of());
    }

    private static Term term(String display, int weight) {
        List<String> tokens = ReviewText.contentTokens(display);
        if (tokens.isEmpty()) {
            throw new IllegalStateException("Lexicon term has no content tokens: '" + display + "'");
        }
        if (weight < 1) {
            throw new IllegalArgumentException("Lexicon weight must be positive for '" + display + "'");
        }
        return new Term(display, tokens, weight);
    }

    private static Map<String, List<String>> buildAliases() {
        Map<String, List<String>> naturalKeys = Map.of(
                "artificial intelligence", List.of("ai", "machine learning", "openai", "chatgpt", "llm",
                        "generative ai", "deep learning", "neural network"),
                "software engineering", List.of("software development", "programming", "devops", "coding",
                        "software engineer"),
                "technology policy", List.of("tech policy", "technology regulation", "tech regulation",
                        "digital policy", "antitrust"),
                "world affairs", List.of("geopolitics", "foreign policy", "international relations", "diplomacy",
                        "diplomatic", "war", "conflict", "summit", "treaty", "sanctions"),
                "business and markets", List.of("economy", "finance", "stock market", "wall street", "earnings",
                        "central bank", "interest rate", "federal reserve", "inflation", "stock", "tariff", "gdp"),
                "science and health", List.of("medicine", "medical research", "public health", "vaccine",
                        "scientist", "research", "study", "disease", "medical", "healthcare", "clinical trial")
        );
        Map<String, List<String>> normalized = new LinkedHashMap<>();
        naturalKeys.forEach((interest, aliases) -> normalized.put(
                String.join(" ", ReviewText.contentTokens(interest)), aliases));
        return Map.copyOf(normalized);
    }

    private static Map<Category, List<Term>> buildCategoryTerms() {
        Map<Category, List<Term>> map = new EnumMap<>(Category.class);

        map.put(Category.WORLD, List.of(
                term("war", 2), term("invasion", 2), term("invade", 2), term("military", 2),
                term("troop", 2), term("airstrike", 2), term("air strike", 2), term("missile", 2),
                term("ceasefire", 2), term("coup", 2), term("conflict", 2), term("united nations", 2),
                term("nato", 2), term("sanction", 2), term("refugee", 2), term("humanitarian", 2),
                term("diplomacy", 2), term("diplomatic", 2), term("geopolitics", 2), term("geopolitical", 2),
                term("peace talk", 2), term("security council", 2), term("world leader", 2),
                term("foreign minister", 2), term("foreign policy", 2), term("armed force", 2),
                term("civil war", 2), term("military aid", 2), term("embassy", 2), term("earthquake", 2),
                term("tsunami", 2), term("volcano", 2), term("hurricane", 2), term("typhoon", 2),
                term("disaster", 2), term("terrorism", 2), term("terrorist", 2), term("terror", 2),
                term("attack", 2),
                term("international", 1), term("global", 1), term("summit", 1), term("treaty", 1),
                term("unrest", 1), term("protest", 1), term("crisis", 1), term("border", 1),
                term("evacuation", 1), term("human right", 1), term("asylum", 1), term("migrant", 1),
                term("migration", 1), term("world", 1), term("abroad", 1), term("foreign", 1),
                term("diplomat", 1), term("envoy", 1), term("ally", 1), term("alliance", 1),
                term("nuclear", 1), term("weapon", 1), term("arms", 1), term("drone", 1),
                term("naval", 1), term("warship", 1), term("airspace", 1), term("territory", 1),
                term("annex", 1), term("separatist", 1), term("insurgent", 1), term("militia", 1),
                term("peacekeeper", 1), term("peacekeeping", 1), term("famine", 1), term("blockade", 1),
                term("occupation", 1), term("rebel", 1), term("rebellion", 1), term("extremist", 1),
                term("militant", 1),
                term("russia", 1), term("russian", 1), term("ukraine", 1), term("ukrainian", 1),
                term("israel", 1), term("israeli", 1), term("gaza", 1), term("palestinian", 1),
                term("iran", 1), term("iranian", 1), term("china", 1), term("chinese", 1),
                term("taiwan", 1), term("taiwanese", 1), term("japan", 1), term("japanese", 1),
                term("north korea", 1), term("south korea", 1), term("korean", 1), term("india", 1),
                term("indian", 1), term("pakistan", 1), term("afghanistan", 1), term("syria", 1),
                term("syrian", 1), term("iraq", 1), term("turkey", 1), term("turkish", 1),
                term("france", 1), term("french", 1), term("germany", 1), term("german", 1),
                term("britain", 1), term("british", 1), term("europe", 1), term("european", 1),
                term("africa", 1), term("african", 1), term("asia", 1), term("asian", 1),
                term("mexico", 1), term("mexican", 1), term("canada", 1), term("canadian", 1),
                term("australia", 1), term("australian", 1), term("united states", 1),
                term("america", 1), term("american", 1), term("washington", 1)
        ));

        map.put(Category.POLITICS, List.of(
                term("election", 2), term("vote", 2), term("ballot", 2), term("parliament", 2),
                term("parliamentary", 2), term("congress", 2), term("congressional", 2),
                term("senate", 2), term("senator", 2), term("president", 2), term("presidential", 2),
                term("prime minister", 2), term("lawmaker", 2), term("legislation", 2),
                term("legislature", 2), term("supreme court", 2), term("constitution", 2),
                term("constitutional", 2), term("referendum", 2), term("impeachment", 2),
                term("candidate", 2), term("white house", 2), term("european parliament", 2),
                term("european commission", 2), term("european union", 2), term("governor", 2),
                term("mayor", 2),
                term("government", 1), term("minister", 1), term("policy", 1), term("law", 1),
                term("bill", 1), term("ruling", 1), term("court", 1), term("cabinet", 1),
                term("coalition", 1), term("opposition", 1), term("party", 1), term("political", 1),
                term("politics", 1), term("poll", 1), term("reform", 1), term("regulation", 1),
                term("regulator", 1), term("campaign", 1), term("voter", 1)
        ));

        map.put(Category.BUSINESS, List.of(
                term("market", 2), term("economy", 2), term("economic", 2), term("economics", 2),
                term("earnings", 2), term("profit", 2), term("revenue", 2), term("bank", 2),
                term("banking", 2), term("inflation", 2), term("interest rate", 2),
                term("rate decision", 2), term("rate hike", 2), term("rate cut", 2),
                term("central bank", 2), term("federal reserve", 2), term("ecb", 2), term("gdp", 2),
                term("tariff", 2), term("merger", 2), term("acquisition", 2), term("ipo", 2),
                term("stock market", 2), term("wall street", 2), term("recession", 2),
                term("bankruptcy", 2), term("supply chain", 2), term("oil price", 2),
                term("opec", 2), term("venture capital", 2), term("layoff", 2),
                term("shareholder", 2), term("dividend", 2), term("private equity", 2),
                term("hedge fund", 2), term("fintech", 2), term("trade deal", 2),
                term("trade war", 2), term("profit warning", 2), term("credit rating", 2),
                term("bond yield", 2), term("funding round", 2),
                term("business", 1), term("company", 1), term("corporate", 1), term("firm", 1),
                term("industry", 1), term("retail", 1), term("sale", 1), term("consumer", 1),
                term("investor", 1), term("share", 1), term("stock", 1), term("trade", 1),
                term("funding", 1), term("startup", 1), term("quarter", 1), term("quarterly", 1),
                term("tax", 1), term("wage", 1), term("job", 1), term("hiring", 1),
                term("price", 1), term("cost", 1), term("oil", 1), term("energy price", 1),
                term("bond", 1), term("currency", 1), term("dollar", 1), term("euro", 1),
                term("export", 1), term("import", 1), term("manufacturer", 1), term("factory", 1),
                term("worker", 1), term("unemployment", 1), term("mortgage", 1), term("loan", 1),
                term("debt", 1), term("budget", 1), term("deficit", 1), term("surplus", 1),
                term("subsidy", 1), term("bailout", 1), term("stake", 1), term("valuation", 1),
                term("pension", 1), term("insurance", 1), term("airline", 1), term("automaker", 1),
                term("retailer", 1), term("brand", 1), term("crypto", 1), term("bitcoin", 1),
                term("cryptocurrency", 1)
        ));

        map.put(Category.TECHNOLOGY, List.of(
                term("technology", 2), term("tech", 2), term("software", 2), term("hardware", 2),
                term("ai", 2), term("artificial intelligence", 2), term("openai", 2),
                term("chatgpt", 2), term("llm", 2), term("machine learning", 2),
                term("semiconductor", 2), term("chip", 2), term("quantum computing", 2),
                term("cybersecurity", 2), term("cyberattack", 2), term("cyber attack", 2),
                term("data breach", 2), term("robot", 2), term("robotics", 2),
                term("smartphone", 2), term("silicon valley", 2), term("social media", 2),
                term("open source", 2), term("programming", 2), term("software engineering", 2),
                term("cloud computing", 2), term("nvidia", 2), term("cyber", 2),
                term("computer", 1), term("computing", 1), term("algorithm", 1), term("internet", 1),
                term("app", 1), term("platform", 1), term("data", 1), term("cloud", 1),
                term("digital", 1), term("device", 1), term("innovation", 1), term("developer", 1),
                term("gadget", 1), term("iphone", 1), term("ipad", 1), term("android", 1),
                term("microsoft", 1), term("google", 1), term("apple", 1), term("meta", 1),
                term("amazon", 1), term("tesla", 1), term("crypto", 1), term("bitcoin", 1),
                term("battery", 1), term("electric vehicle", 1), term("quantum", 1),
                term("satellite", 1), term("breach", 1)
        ));

        map.put(Category.SCIENCE, List.of(
                term("science", 2), term("scientist", 2), term("research", 2), term("researcher", 2),
                term("study", 2), term("discovery", 2), term("discover", 2), term("experiment", 2),
                term("physics", 2), term("chemistry", 2), term("biology", 2), term("astronomy", 2),
                term("nasa", 2), term("spacecraft", 2), term("rocket", 2), term("telescope", 2),
                term("exoplanet", 2), term("dinosaur", 2), term("fossil", 2), term("archaeology", 2),
                term("archaeologist", 2), term("genome", 2), term("genetics", 2), term("gene", 2),
                term("dna", 2), term("mathematics", 2), term("laboratory", 2), term("particle", 2),
                term("molecule", 2), term("atom", 2), term("evolution", 2), term("asteroid", 2),
                term("satellite", 2), term("space mission", 2),
                term("breakthrough", 1), term("quantum", 1), term("university", 1),
                term("professor", 1), term("space", 1), term("planet", 1), term("mission", 1),
                term("moon", 1), term("mars", 1), term("species", 1), term("theory", 1),
                term("hypothesis", 1), term("scientific", 1), term("lab", 1), term("nobel", 1)
        ));

        map.put(Category.HEALTH, List.of(
                term("health", 2), term("healthcare", 2), term("health care", 2), term("medical", 2),
                term("medicine", 2), term("hospital", 2), term("doctor", 2), term("patient", 2),
                term("disease", 2), term("virus", 2), term("vaccine", 2), term("vaccination", 2),
                term("outbreak", 2), term("epidemic", 2), term("pandemic", 2), term("cancer", 2),
                term("diabetes", 2), term("mental health", 2), term("clinical trial", 2),
                term("public health", 2), term("infection", 2), term("world health organization", 2),
                term("fda", 2), term("nhs", 2), term("cdc", 2), term("dementia", 2),
                term("alzheimer", 2), term("obesity", 2), term("covid", 2), term("measles", 2),
                term("malaria", 2), term("hiv", 2), term("pharma", 2), term("pharmaceutical", 2),
                term("antibiotic", 2), term("antimicrobial", 2), term("opioid", 2),
                term("surgery", 2), term("therapy", 2), term("heart attack", 3),
                term("flu", 1), term("drug", 1), term("treatment", 1), term("nutrition", 1),
                term("diet", 1), term("fitness", 1), term("sleep", 1), term("injury", 1),
                term("nurse", 1), term("clinic", 1), term("wellness", 1), term("symptom", 1),
                term("diagnosis", 1), term("transplant", 1), term("pregnancy", 1),
                term("fertility", 1), term("autism", 1), term("depression", 1), term("anxiety", 1),
                term("addiction", 1), term("smoking", 1), term("vaping", 1), term("alcohol", 1)
        ));

        map.put(Category.CLIMATE, List.of(
                term("climate", 3), term("climate change", 3), term("global warming", 3),
                term("emission", 2), term("carbon", 2), term("greenhouse gas", 2), term("net zero", 2),
                term("renewable", 2), term("renewable energy", 2), term("solar power", 2),
                term("wind power", 2), term("fossil fuel", 2), term("drought", 2), term("heatwave", 2),
                term("heat wave", 2), term("wildfire", 2), term("flood", 2), term("sea level", 2),
                term("deforestation", 2), term("biodiversity", 2), term("sustainability", 2),
                term("extreme weather", 2), term("paris agreement", 2), term("ipcc", 2),
                term("clean energy", 2), term("green energy", 2), term("carbon emission", 2),
                term("electric vehicle", 2), term("global temperature", 2),
                term("climate scientist", 2), term("climate crisis", 2), term("rainforest", 2),
                term("solar panel", 2), term("wind farm", 2), term("recycling", 2),
                term("pollution", 2), term("environment", 2), term("environmental", 2),
                term("co2", 2), term("glacier", 2),
                term("conservation", 1), term("ecosystem", 1), term("plastic", 1),
                term("arctic", 1), term("antarctic", 1), term("temperature", 1), term("monsoon", 1),
                term("rainfall", 1), term("energy", 1), term("solar", 1)
        ));

        map.put(Category.CULTURE, List.of(
                term("culture", 2), term("cultural", 2), term("film", 2), term("movie", 2),
                term("cinema", 2), term("music", 2), term("album", 2), term("artist", 2),
                term("museum", 2), term("gallery", 2), term("novel", 2), term("book", 2),
                term("literature", 2), term("theatre", 2), term("theater", 2), term("broadway", 2),
                term("oscar", 2), term("grammy", 2), term("emmy", 2), term("celebrity", 2),
                term("fashion", 2), term("television", 2), term("netflix", 2), term("disney", 2),
                term("exhibition", 2), term("religion", 2), term("cuisine", 2), term("opera", 2),
                term("photography", 2), term("video game", 2), term("comic", 2), term("concert", 2),
                term("festival", 2), term("actor", 2), term("actress", 2), term("director", 2),
                term("hollywood", 2), term("bollywood", 2), term("painting", 2),
                term("sculpture", 2), term("poet", 2), term("poetry", 2), term("poem", 2),
                term("fiction", 2), term("bestseller", 2), term("jazz", 2), term("orchestra", 2),
                term("ballet", 2),
                term("art", 1), term("design", 1), term("travel", 1),
                term("tourism", 1), term("heritage", 1), term("tradition", 1), term("food", 1),
                term("restaurant", 1), term("award", 1), term("author", 1), term("writer", 1),
                term("song", 1), term("band", 1), term("streaming", 1), term("series", 1),
                term("tv", 1), term("publisher", 1), term("magazine", 1), term("photographer", 1),
                term("sculptor", 1), term("gaming", 1), term("dance", 1), term("comedy", 1),
                term("drama", 1), term("podcast", 1), term("influencer", 1)
        ));

        map.put(Category.SPORTS, List.of(
                term("sport", 2), term("tournament", 2), term("championship", 2),
                term("champion", 2), term("league", 2), term("cup", 2), term("olympic", 2),
                term("medal", 2), term("football", 2), term("soccer", 2), term("basketball", 2),
                term("baseball", 2), term("tennis", 2), term("golf", 2), term("cricket", 2),
                term("rugby", 2), term("hockey", 2), term("boxing", 2), term("formula one", 2),
                term("nba", 2), term("nfl", 2), term("mlb", 2), term("premier league", 2),
                term("champions league", 2), term("world cup", 2), term("wimbledon", 2),
                term("fifa", 2), term("uefa", 2), term("athlete", 2), term("quarterback", 2),
                term("pitcher", 2), term("striker", 2), term("midfielder", 2), term("referee", 2),
                term("playoff", 2), term("semi-final", 2), term("quarterfinal", 2),
                term("marathon", 2), term("cycling", 2), term("tour de france", 2),
                term("grand prix", 2), term("f1", 2), term("world series", 2),
                term("super bowl", 2), term("stanley cup", 2), term("stadium", 2),
                term("team", 1), term("player", 1), term("match", 1), term("game", 1),
                term("coach", 1), term("victory", 1), term("fan", 1)
        ));

        map.put(Category.OTHER, List.of(
                term("viral", 1), term("viral video", 1), term("odd", 1), term("oddity", 1),
                term("lifestyle", 1), term("weather", 1), term("history", 1),
                term("historical", 1), term("anniversary", 1), term("celebration", 1),
                term("obituary", 1), term("mystery", 1), term("unusual", 1), term("trending", 1),
                term("weird", 1), term("curiosity", 1), term("quirky", 1)
        ));

        return map;
    }

    private static Map<Category, Integer> buildBaselines() {
        Map<Category, Integer> baselines = new EnumMap<>(Category.class);
        baselines.put(Category.WORLD, 36);
        baselines.put(Category.POLITICS, 34);
        baselines.put(Category.BUSINESS, 30);
        baselines.put(Category.TECHNOLOGY, 28);
        baselines.put(Category.SCIENCE, 26);
        baselines.put(Category.HEALTH, 30);
        baselines.put(Category.CLIMATE, 34);
        baselines.put(Category.CULTURE, 18);
        baselines.put(Category.SPORTS, 16);
        baselines.put(Category.OTHER, 16);
        return Map.copyOf(baselines);
    }

    private static Set<String> buildNonEntityWords() {
        Set<String> words = new LinkedHashSet<>();
        words.addAll(Set.of(
                "new", "old", "big", "small", "major", "minor", "top", "best", "worst",
                "first", "second", "third", "last", "next", "more", "most", "less", "least",
                "many", "few", "several", "some", "all", "any", "one", "two", "three", "four",
                "five", "six", "seven", "eight", "nine", "ten", "hundred", "thousand", "million",
                "billion", "record", "historic", "unprecedented", "breaking", "exclusive", "live",
                "watch", "update", "opinion", "analysis", "explainer", "review", "report",
                "study", "survey", "data", "poll", "research", "scientist", "researcher",
                "expert", "official", "leader", "government", "lawmaker", "politician",
                "president", "minister", "prime", "central", "federal", "national",
                "international", "global", "local", "state", "public", "private", "world", "war",
                "election", "market", "stock", "economy", "business", "company", "firm", "bank",
                "investor", "worker", "people", "user", "customer", "consumer", "voter",
                "police", "judge", "court", "health", "medical", "science", "climate", "weather",
                "technology", "tech", "artificial", "software", "energy", "sport", "culture",
                "film", "music", "art", "food", "travel", "virus", "vaccine", "covid", "industry",
                "massive", "huge", "giant", "deadly", "fatal", "severe", "extreme", "general",
                "earthquake", "flood", "wildfire", "storm", "hurricane", "typhoon", "disaster",
                "crisis", "attack", "crash", "explosion", "shooting", "protest", "outbreak", "pandemic",
                "disease", "drug", "healthcare", "rule", "law", "case", "trial", "deal", "plan",
                "talk", "vote", "bid", "cut", "rise", "fall", "surge", "plunge", "rally", "peace",
                "trade", "price", "cost", "job", "wage", "tax", "tariff", "oil", "power", "water",
                "home", "city", "country", "nation", "region", "area", "year", "day", "week", "month",
                "time", "way", "thing", "part", "place",
                "announce", "launch", "unveil", "release", "reveal", "say", "warn", "call", "urge",
                "back", "hold", "hit", "erupt", "rage", "spread", "grow", "jump", "slump", "soar",
                "tumble", "climb", "gain", "lose", "lead", "trail", "beat", "win", "face", "open",
                "close", "sign", "pass", "aim", "meet", "visit", "die", "kill", "strike", "start",
                "end", "continue", "remain", "become", "seek", "expect", "approve", "reject", "halt",
                "expand", "reduce", "increase", "decrease", "help", "hurt", "save", "spend", "pay", "earn",
                "ai", "us", "uk", "eu", "un", "who"
        ));
        return Set.copyOf(words);
    }
}
