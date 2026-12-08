package com.healthai.platform.service.impl;

import com.healthai.platform.dto.DoctorDto;
import com.healthai.platform.exception.ResourceNotFoundException;
import com.healthai.platform.mapper.DoctorMapper;
import com.healthai.platform.repository.DoctorRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Read-only doctor directory (optionally filtered by specialty).
 */
@Service
@RequiredArgsConstructor
public class DoctorService {

    private final DoctorRepository doctorRepository;
    private final DoctorMapper doctorMapper;

    @Transactional(readOnly = true)
    public List<DoctorDto> list(String specialty) {
        var doctors = specialty == null || specialty.isBlank()
                ? doctorRepository.findAllWithUser()
                : doctorRepository.findBySpecialtyWithUser(specialty.trim());
        return doctors.stream().map(doctorMapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public DoctorDto get(UUID id) {
        return doctorRepository.findById(id).map(doctorMapper::toDto)
                .orElseThrow(() -> ResourceNotFoundException.of("Doctor", id));
    }
}
