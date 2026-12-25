package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantHistory;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantMemory;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Map;

@RestController
@SaCheckLogin
@RequiredArgsConstructor
@RequestMapping("/vls/assistant/history")
public class VlsAssistantHistoryController {
    private static final String PLATFORM = "vls.assistant.verifiedPlatformId";
    private final VlsAssistantHistory history;
    private final VlsAssistantMemory memory;

    @GetMapping
    public R<List<Map<String, Object>>> list(@RequestAttribute(PLATFORM) String platform,
            @RequestParam(defaultValue = "1") int page, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(history.list(platform, page));
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> read(@RequestAttribute(PLATFORM) String platform, @PathVariable String id,
            @RequestParam(defaultValue = "0") long before, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(history.read(platform, id, before));
    }

    @GetMapping("/{id}/events/{eventId}/delivery")
    @SaCheckPermission("active-safety:events:list")
    public R<String> delivery(@RequestAttribute(PLATFORM) String platform, @PathVariable String id,
                              @PathVariable long eventId, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(history.delivery(platform, id, eventId));
    }

    @PostMapping("/{id}/messages")
    public R<Boolean> append(@RequestAttribute(PLATFORM) String platform, @PathVariable String id,
                             @RequestBody VlsAssistantHistory.Message input) {
        history.append(platform, id, input);
        return R.data(true);
    }

    @DeleteMapping("/{id}")
    public R<Boolean> delete(@RequestAttribute(PLATFORM) String platform, @PathVariable String id) {
        history.delete(platform, id);
        memory.erase(id);
        return R.data(true);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public R<Void> invalidBody() {
        return R.fail("聊天记录格式无效");
    }
}
