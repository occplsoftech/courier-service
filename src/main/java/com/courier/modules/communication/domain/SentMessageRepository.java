package com.courier.modules.communication.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface SentMessageRepository extends JpaRepository<SentMessage, UUID>, JpaSpecificationExecutor<SentMessage> {
}
