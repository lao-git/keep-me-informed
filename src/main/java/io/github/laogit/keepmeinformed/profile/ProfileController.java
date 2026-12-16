package io.github.laogit.keepmeinformed.profile;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {

    private final ProfileService profileService;

    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    @GetMapping
    public InterestProfileResponse getProfile() {
        return profileService.getProfile();
    }

    @PutMapping
    public ProfileUpdateResponse updateProfile(@RequestBody ProfileUpdateRequest request) {
        return profileService.updateInterests(request);
    }
}
