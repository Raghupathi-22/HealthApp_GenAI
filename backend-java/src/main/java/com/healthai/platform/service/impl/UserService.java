package com.healthai.platform.service.impl;

import com.healthai.platform.audit.AuditAction;
import com.healthai.platform.audit.AuditService;
import com.healthai.platform.domain.entity.User;
import com.healthai.platform.dto.UpdateProfileRequest;
import com.healthai.platform.dto.UserDto;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.UserMapper;
import com.healthai.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Reads and updates the authenticated user's own account profile.
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public UserDto getCurrentUser(UUID userId) {
        return userMapper.toDto(find(userId));
    }

    @Transactional
    public UserDto updateCurrentUser(UUID userId, UpdateProfileRequest request) {
        User user = find(userId);
        user.setFullName(request.fullName().trim());
        user.setPhone(blankToNull(request.phone()));
        user.setDateOfBirth(request.dateOfBirth());
        user.setGender(blankToNull(request.gender()));
        userRepository.saveAndFlush(user);
        auditService.log(userId, AuditAction.PROFILE_UPDATED, "user", userId);
        return userMapper.toDto(user);
    }

    private User find(UUID userId) {
        return userRepository.findById(userId).orElseThrow(() -> ResourceNotFoundException.of("User", userId));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
