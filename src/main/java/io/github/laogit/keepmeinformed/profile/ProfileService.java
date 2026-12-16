package io.github.laogit.keepmeinformed.profile;

import io.github.laogit.keepmeinformed.review.ReviewReport;
import io.github.laogit.keepmeinformed.review.ReviewService;
import io.github.laogit.keepmeinformed.web.error.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads and updates the reader's interest profile. Because relevance is defined as fit
 * to this profile, a changed profile immediately re-reviews every stored story.
 */
@Service
public class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);
    private static final int MAX_RAW_ENTRIES = 100;

    private final InterestProfileRepository profileRepository;
    private final ReviewService reviewService;
    private final Clock clock;

    public ProfileService(InterestProfileRepository profileRepository, ReviewService reviewService, Clock clock) {
        this.profileRepository = profileRepository;
        this.reviewService = reviewService;
        this.clock = clock;
    }

    public InterestProfileResponse getProfile() {
        return InterestProfileResponse.from(loadProfile());
    }

    /**
     * Validates and stores a new interest list. When the list changed, all existing
     * articles are re-reviewed before returning so stored relevance scores stay
     * consistent. Re-review can be slow when an LLM engine is configured.
     */
    public ProfileUpdateResponse updateInterests(ProfileUpdateRequest request) {
        List<String> interests = normalizeInterests(request == null ? null : request.interests());
        InterestProfileEntity profile = loadProfile();
        if (sameInterests(profile.getInterests(), interests)) {
            return new ProfileUpdateResponse(InterestProfileResponse.from(profile), false, ReviewReport.empty());
        }
        profile.updateInterests(interests, clock.instant());
        InterestProfileEntity saved = profileRepository.saveAndFlush(profile);
        log.info("profile_updated interestCount={} revision={}", interests.size(), saved.getRevision());
        ReviewReport review = reviewService.reviewAll();
        return new ProfileUpdateResponse(
                new InterestProfileResponse(interests, saved.getUpdatedAt()),
                true,
                review);
    }

    /**
     * Trims, drops blank entries, removes case-insensitive duplicates and enforces
     * 1-20 interests of at most 60 characters. Validation happens before any write.
     */
    public static List<String> normalizeInterests(List<String> raw) {
        if (raw == null) {
            throw ApiException.badRequest("invalid_interests", "interests is required.");
        }
        if (raw.size() > MAX_RAW_ENTRIES) {
            throw ApiException.badRequest("invalid_interests", "Provide at most " + MAX_RAW_ENTRIES + " raw interest entries.");
        }
        Map<String, String> unique = new LinkedHashMap<>();
        for (String entry : raw) {
            if (entry == null) {
                continue;
            }
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.length() > InterestProfileEntity.MAX_INTEREST_LENGTH) {
                throw ApiException.badRequest("invalid_interests",
                        "Each interest must be at most " + InterestProfileEntity.MAX_INTEREST_LENGTH + " characters.");
            }
            unique.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
        }
        if (unique.isEmpty()) {
            throw ApiException.badRequest("invalid_interests", "Add at least one interest.");
        }
        List<String> normalized = new ArrayList<>(unique.values());
        if (normalized.size() > InterestProfileEntity.MAX_INTERESTS) {
            throw ApiException.badRequest("invalid_interests",
                    "Add at most " + InterestProfileEntity.MAX_INTERESTS + " interests.");
        }
        return List.copyOf(normalized);
    }

    private static boolean sameInterests(List<String> current, List<String> candidate) {
        if (current.size() != candidate.size()) {
            return false;
        }
        for (int i = 0; i < current.size(); i++) {
            if (!current.get(i).equalsIgnoreCase(candidate.get(i))) {
                return false;
            }
        }
        return true;
    }

    private InterestProfileEntity loadProfile() {
        return profileRepository.findWithInterestsById(InterestProfileEntity.SINGLETON_ID)
                .orElseThrow(() -> new IllegalStateException("Interest profile has not been seeded."));
    }
}
