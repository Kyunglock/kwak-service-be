package com.investment.portal.api.controller.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

// 프로덕션 @EnableMethodSecurity 자체는 SecurityConfig에 있음 — 여기선 @PreAuthorize 규칙만 검증
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ConversationControllerMethodSecurityTest.Config.class)
class ConversationControllerMethodSecurityTest {

    @Autowired
    ConversationController controller;

    @Test
    @WithMockUser(roles = "USER")
    void ordinaryUserCannotReadOrApprove() {
        assertThatThrownBy(() -> controller.reviews(0)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.decide(1, ConversationController.Decision.HOLDINGS_NEWS))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanReview() {
        assertThatCode(() -> controller.reviews(0)).doesNotThrowAnyException();
        assertThatCode(() -> controller.decide(1, ConversationController.Decision.IGNORE)).doesNotThrowAnyException();
    }

    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean
        ConversationController conversationController() {
            return new ConversationController(mock(JdbcTemplate.class), new ObjectMapper());
        }
    }
}
