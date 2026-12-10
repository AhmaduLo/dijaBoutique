package com.example.dijasaliou.repository;

import com.example.dijasaliou.entity.SignatureEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SignatureRepository extends JpaRepository<SignatureEntity, String> {

    Optional<SignatureEntity> findByIdAndTenant_Id(String id, Long tenantId);
}
