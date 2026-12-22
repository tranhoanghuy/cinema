package com.cinetix.chat.adapter.rest;

import com.cinetix.chat.application.ChatApplicationService;
import com.cinetix.chat.domain.model.Conversation;
import com.cinetix.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatControllerOwnershipTest {

    private final UUID owner = UUID.randomUUID();
    private final UUID conversationId = UUID.randomUUID();

    private ChatApplicationService service;
    private ChatController controller;

    @BeforeEach
    void setUp() {
        service = mock(ChatApplicationService.class);
        when(service.getConversation(conversationId))
            .thenReturn(Conversation.builder().id(conversationId).customerId(owner).build());
        when(service.getMessages(conversationId, 0, 50)).thenReturn(List.of());
        controller = new ChatController(service);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void owner_canReadAndClose() {
        signIn(owner);
        controller.getMessages(conversationId, 0, 50);
        controller.close(conversationId);
        verify(service).closeConversation(conversationId);
    }

    @Test
    void otherCustomer_getsNotFound_andCannotClose() {
        signIn(UUID.randomUUID(), "CUSTOMER");
        assertThatThrownBy(() -> controller.getMessages(conversationId, 0, 50))
            .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> controller.close(conversationId)).isInstanceOf(ResourceNotFoundException.class);
        verify(service, never()).getMessages(conversationId, 0, 50);
        verify(service, never()).closeConversation(conversationId);
    }

    @Test
    void staffAndAdmin_canHandleAnyConversation() {
        signIn(UUID.randomUUID(), "STAFF");
        controller.getMessages(conversationId, 0, 50);
        signIn(UUID.randomUUID(), "ADMIN");
        controller.close(conversationId);
        verify(service).closeConversation(conversationId);
    }

    private static void signIn(UUID userId, String... roles) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
            Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }
}
