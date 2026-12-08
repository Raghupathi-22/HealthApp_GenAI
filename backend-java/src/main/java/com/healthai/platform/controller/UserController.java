package com.healthai.platform.controller;

import com.healthai.platform.dto.UpdateProfileRequest;
import com.healthai.platform.dto.UserDto;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.impl.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current-user profile endpoints.
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@Tag(name = "Users", description = "Current user profile")
public class UserController {

    private final UserService userService;

    @GetMapping("/me")
    @Operation(summary = "Get the authenticated user's profile")
    public UserDto me(@AuthenticationPrincipal UserPrincipal me) {
        return userService.getCurrentUser(me.id());
    }

    @PutMapping("/me")
    @Operation(summary = "Update the authenticated user's profile")
    public UserDto update(@AuthenticationPrincipal UserPrincipal me, @Valid @RequestBody UpdateProfileRequest request) {
        return userService.updateCurrentUser(me.id(), request);
    }
}
