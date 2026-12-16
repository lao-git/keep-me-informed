package io.github.laogit.keepmeinformed.profile;

import io.github.laogit.keepmeinformed.review.ReviewReport;
import io.github.laogit.keepmeinformed.review.ReviewService;
import io.github.laogit.keepmeinformed.web.error.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProfileServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    @Mock
    private InterestProfileRepository profileRepository;

    @Mock
    private ReviewService reviewService;

    private ProfileService profileService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        profileService = new ProfileService(profileRepository, reviewService, clock);
    }

    @Test
    void normalizesByTrimmingDroppingBlanksAndRemovingCaseInsensitiveDuplicates() {
        List<String> normalized = ProfileService.normalizeInterests(List.of(
                "  Artificial Intelligence  ", "", "   ", "ARTIFICIAL INTELLIGENCE", "world affairs", "World Affairs", "Science"));

        assertThat(normalized).containsExactly("Artificial Intelligence", "world affairs", "Science");
    }

    @Test
    void rejectsNullEmptyAndOversizedInterestLists() {
        assertThatThrownBy(() -> ProfileService.normalizeInterests(null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("required");
        assertThatThrownBy(() -> ProfileService.normalizeInterests(List.of(" ", "")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("at least one");
        assertThatThrownBy(() -> ProfileService.normalizeInterests(List.of("a".repeat(61))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("60");
        List<String> tooMany = IntStream.range(0, 21).mapToObj(i -> "topic " + i).toList();
        assertThatThrownBy(() -> ProfileService.normalizeInterests(tooMany))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("20");
    }

    @Test
    void unchangedInterestsDoNotWriteOrReReview() {
        InterestProfileEntity profile = InterestProfileEntity.create(List.of("artificial intelligence", "world affairs"), NOW);
        when(profileRepository.findWithInterestsById(1L)).thenReturn(Optional.of(profile));

        ProfileUpdateResponse response = profileService.updateInterests(
                new ProfileUpdateRequest(List.of(" Artificial Intelligence ", "WORLD AFFAIRS", "world affairs")));

        assertThat(response.changed()).isFalse();
        assertThat(response.review()).isEqualTo(ReviewReport.empty());
        assertThat(response.profile().interests()).containsExactly("artificial intelligence", "world affairs");
        verify(profileRepository, never()).saveAndFlush(any());
        verify(reviewService, never()).reviewAll();
    }

    @Test
    void changedInterestsAreSavedThenExistingStoriesAreReReviewed() {
        InterestProfileEntity profile = InterestProfileEntity.create(List.of("artificial intelligence", "world affairs"), NOW);
        when(profileRepository.findWithInterestsById(1L)).thenReturn(Optional.of(profile));
        when(profileRepository.saveAndFlush(any(InterestProfileEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        ReviewReport report = new ReviewReport(4, 4, 0, 1);
        when(reviewService.reviewAll()).thenReturn(report);

        ProfileUpdateResponse response = profileService.updateInterests(
                new ProfileUpdateRequest(List.of("space exploration", "artificial intelligence", "space exploration")));

        assertThat(response.changed()).isTrue();
        assertThat(response.profile().interests()).containsExactly("space exploration", "artificial intelligence");
        assertThat(response.profile().updatedAt()).isEqualTo(NOW);
        assertThat(response.review()).isEqualTo(report);

        ArgumentCaptor<InterestProfileEntity> saved = ArgumentCaptor.forClass(InterestProfileEntity.class);
        verify(profileRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getInterests()).containsExactly("space exploration", "artificial intelligence");
        assertThat(saved.getValue().getRevision()).isEqualTo(2L);
        verify(reviewService).reviewAll();
    }

    @Test
    void missingProfileFailsClearly() {
        when(profileRepository.findWithInterestsById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(profileService::getProfile)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not been seeded");
    }
}
