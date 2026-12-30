package com.MyChart.settings;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface HospitalSettingsRepository extends JpaRepository<HospitalSettings, UUID> {}
