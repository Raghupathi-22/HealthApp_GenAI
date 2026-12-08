package com.healthai.platform.mapper;

import com.healthai.platform.domain.entity.User;
import com.healthai.platform.dto.UserDto;
import org.springframework.stereotype.Component;

/**
 * Maps {@link User} entities to {@link UserDto} (never exposes the password hash).
 */
@Component
public class UserMapper {

    public UserDto toDto(User user) {
        return new UserDto(user.getId(), user.getEmail(), user.getFullName(), user.getRole(), user.getPhone(),
                user.getDateOfBirth(), user.getGender(), user.getCreatedAt());
    }
}
