package jp.hairia.chat.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.notification.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private NotificationService notify;

    private ChatService chatService;

    private CurrentUser hairdresser;
    private CurrentUser customer;

    @BeforeEach
    void setUp() {
        chatService = new ChatService(jdbc);
        ReflectionTestUtils.setField(chatService, "notify", notify);

        hairdresser = mock(CurrentUser.class);
        lenient().when(hairdresser.userId()).thenReturn(200L);
        lenient().when(hairdresser.profileId()).thenReturn(20L);
        lenient().when(hairdresser.isHairdresser()).thenReturn(true);

        customer = mock(CurrentUser.class);
        lenient().when(customer.userId()).thenReturn(300L);
        lenient().when(customer.profileId()).thenReturn(30L);
        lenient().when(customer.isHairdresser()).thenReturn(false);
    }

    private void stubRoom(long hid, long cid, Long roomId) {
        if (roomId == null) {
            when(jdbc.queryForList(startsWith("select cr.chat_room_id"), eq(hid), eq(cid)))
                    .thenReturn(Collections.emptyList());
        } else {
            when(jdbc.queryForList(startsWith("select cr.chat_room_id"), eq(hid), eq(cid)))
                    .thenReturn(List.of(Map.of("chat_room_id", roomId)));
        }
    }

    // --- messages ---

    @Test
    void messages_forHairdresserAndCustomer() {
        List<Map<String, Object>> expected = List.of(Map.of("id", 1L, "t", "こんにちは"));
        when(jdbc.queryForList(contains("where l.hairdresser_id = ? and l.link_status = 'ACTIVE'"), eq(20L)))
                .thenReturn(expected);
        when(jdbc.queryForList(contains("where l.customer_id = ? and l.link_status = 'ACTIVE'"), eq(30L)))
                .thenReturn(expected);

        assertEquals(expected, chatService.messages(hairdresser));
        assertEquals(expected, chatService.messages(customer));
    }

    // --- room / send ---

    @Test
    void send_roomNotFound_throwsForbidden() {
        stubRoom(20L, 10L, null);

        assertThrows(ApiException.class, () ->
                chatService.send(hairdresser, Map.of("withId", 10L, "body", "テスト")));
    }

    @Test
    void send_bothImageAndTextEmpty_throwsBadRequest() {
        stubRoom(20L, 10L, 99L);

        Map<String, Object> body = new HashMap<>();
        body.put("withId", 10L);
        body.put("body", "");
        body.put("image", 12345); // String 以外も通して分岐を網羅

        ApiException ex = assertThrows(ApiException.class, () -> chatService.send(hairdresser, body));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void send_shortTextAsHairdresser_insertsTextAndNotifiesPartner() {
        stubRoom(20L, 10L, 99L);

        chatService.send(hairdresser, Map.of("withId", 10L, "body", "予約確認です"));

        verify(jdbc).update(startsWith("insert into chat_messages"),
                eq(99L), eq(200L), eq("TEXT"), eq("予約確認です"), isNull());
        verify(notify).toPartner(hairdresser, 10L, "CHAT", "新着メッセージ", "予約確認です");
    }

    @Test
    void send_longTextOver30CharsAsCustomer_truncatesWithEllipsis() {
        stubRoom(10L, 30L, 88L);
        String longText = "あ".repeat(35);
        String expectedPreview = "あ".repeat(30) + "…";

        chatService.send(customer, Map.of("withId", 10L, "body", longText));

        verify(jdbc).update(startsWith("insert into chat_messages"),
                eq(88L), eq(300L), eq("TEXT"), eq(longText), isNull());
        verify(notify).toPartner(customer, 10L, "CHAT", "新着メッセージ", expectedPreview);
    }

    @Test
    void send_withValidImageUri_insertsImageAndNotifiesPhoto() {
        stubRoom(20L, 10L, 99L);
        String img = "data:image/png;base64,iVBORw0KGgo=";

        chatService.send(hairdresser, Map.of("withId", 10L, "body", "", "image", img));

        verify(jdbc).update(startsWith("insert into chat_messages"),
                eq(99L), eq(200L), eq("IMAGE"), isNull(), eq(img));
        verify(notify).toPartner(hairdresser, 10L, "CHAT", "新着メッセージ", "写真が届きました");
    }

    // --- read ---

    @Test
    void read_marksUnreadMessagesAsRead() {
        stubRoom(20L, 10L, 99L);

        chatService.read(hairdresser, 10L);

        verify(jdbc).update(startsWith("insert into message_reads"), eq(200L), eq(99L), eq(200L));
    }
}