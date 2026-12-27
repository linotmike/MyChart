package com.MyChart.testlab;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import java.util.Optional;

interface TestLabRepository extends JpaRepository<TestLabState, Integer> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TestLabState s where s.id = 1")
    Optional<TestLabState> lockState();
}
