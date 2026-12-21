package com.courier.modules.push.infrastructure;

import com.courier.modules.push.domain.PushMessage;
import com.courier.modules.push.domain.PushSender;
import lombok.extern.slf4j.Slf4j;

/** Used while no Firebase service-account file is configured: push is off and nothing leaves the server. */
@Slf4j
public class NoOpPushSender implements PushSender {

    @Override
    public Result send(String token, PushMessage message) {
        log.debug("Push is not configured (push.fcm.credentials-file); not sending \"{}\"", message.title());
        return Result.DISABLED;
    }

    @Override
    public boolean enabled() {
        return false;
    }
}
