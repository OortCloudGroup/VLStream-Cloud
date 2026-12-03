package com.ruoyi.framework.web.exception;

import com.ruoyi.common.core.domain.R;
import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.client.RedisTimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

@Tag("dev")
class GlobalExceptionHandlerTest {
    @Test
    void hidesCacheCommandArgumentsInDirectAndWrappedFailures() {
        String diagnostic = "Redis server response timeout. Command: GET, params: [private-test-argument]";
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        R<Void> direct = handler.handleRuntimeException(new RedisTimeoutException(diagnostic), null);
        R<Void> wrapped = handler.handleException(new Exception(new RedisTimeoutException(diagnostic)), null);
        R<Void> business = handler.handleServiceException(new ServiceException(diagnostic), null);
        assertEquals(503, direct.getCode());
        assertFalse(direct.getMsg().contains("private-test-argument"));
        assertEquals(direct.getMsg(), wrapped.getMsg());
        assertEquals(direct.getMsg(), business.getMsg());
    }
}
