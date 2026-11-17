package cn.edu.sit.ragbackend.repository;

import cn.edu.sit.ragbackend.model.RateLimitConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RateLimitConfigRepository extends JpaRepository<RateLimitConfig, String> {
}
