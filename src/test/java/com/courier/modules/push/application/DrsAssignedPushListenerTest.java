package com.courier.modules.push.application;

import com.courier.modules.push.domain.PushMessage;
import com.courier.modules.push.domain.PushSender;
import com.courier.modules.push.infrastructure.NoOpPushSender;
import com.courier.modules.shipment.application.event.DrsAssigned;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DrsAssignedPushListenerTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BOY = UUID.randomUUID();
    private static final UUID OFFICE = UUID.randomUUID();

    private final PushSender sender = mock(PushSender.class);
    private final DeviceTokenService tokens = mock(DeviceTokenService.class);
    private final DrsAssignedPushListener listener = new DrsAssignedPushListener(sender, tokens);

    @Test
    @DisplayName("sends \"New DRS assigned\" to every token of the delivery boy")
    void sendsToAllTokens() {
        when(sender.enabled()).thenReturn(true);
        when(tokens.tokensOf(COMPANY, BOY)).thenReturn(List.of("phone-1", "phone-2"));
        when(sender.send(anyString(), any())).thenReturn(PushSender.Result.SENT);

        listener.on(new DrsAssigned(COMPANY, BOY, "DRS000042", 5, OFFICE));

        ArgumentCaptor<PushMessage> message = ArgumentCaptor.forClass(PushMessage.class);
        verify(sender).send(eq("phone-1"), message.capture());
        verify(sender).send(eq("phone-2"), any());
        assertThat(message.getValue().title()).isEqualTo("New DRS assigned");
        assertThat(message.getValue().body()).isEqualTo("DRS000042 · 5 shipments");
        assertThat(message.getValue().data()).isEqualTo(Map.of("type", "DRS_ASSIGNED", "drsNumber", "DRS000042"));
        verify(tokens, never()).forget(anyString());
    }

    @Test
    @DisplayName("one shipment reads \"1 shipment\"")
    void singular() {
        assertThat(DrsAssignedPushListener.message(new DrsAssigned(COMPANY, BOY, "DRS1", 1, OFFICE)).body())
                .isEqualTo("DRS1 · 1 shipment");
    }

    @Test
    @DisplayName("a token FCM calls unregistered is forgotten; the others are kept")
    void forgetsInvalidToken() {
        when(sender.enabled()).thenReturn(true);
        when(tokens.tokensOf(COMPANY, BOY)).thenReturn(List.of("dead", "alive", "flaky"));
        when(sender.send(eq("dead"), any())).thenReturn(PushSender.Result.INVALID_TOKEN);
        when(sender.send(eq("alive"), any())).thenReturn(PushSender.Result.SENT);
        when(sender.send(eq("flaky"), any())).thenReturn(PushSender.Result.FAILED);

        listener.on(new DrsAssigned(COMPANY, BOY, "DRS1", 2, OFFICE));

        verify(tokens).forget("dead");
        verify(tokens, never()).forget("alive");
        verify(tokens, never()).forget("flaky");
    }

    @Test
    @DisplayName("push not configured: nothing is looked up or sent")
    void noOpWhenNotConfigured() {
        DrsAssignedPushListener off = new DrsAssignedPushListener(new NoOpPushSender(), tokens);

        off.on(new DrsAssigned(COMPANY, BOY, "DRS1", 2, OFFICE));

        verifyNoInteractions(tokens);
    }

    @Test
    @DisplayName("the delivery boy's own DRS is not pushed to him")
    void selfAssignSkipped() {
        when(sender.enabled()).thenReturn(true);

        listener.on(new DrsAssigned(COMPANY, BOY, "DRS1", 2, BOY));

        verifyNoInteractions(tokens);
        verify(sender, never()).send(anyString(), any());
    }

    @Test
    @DisplayName("a sender failure never escapes the listener")
    void failureSwallowed() {
        when(sender.enabled()).thenReturn(true);
        when(tokens.tokensOf(COMPANY, BOY)).thenThrow(new IllegalStateException("db down"));

        listener.on(new DrsAssigned(COMPANY, BOY, "DRS1", 2, OFFICE));
    }
}
