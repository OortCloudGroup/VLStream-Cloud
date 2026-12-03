package com.ruoyi.vlstream.test.vlstream.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.ruoyi.vlstream.test.vlstream.service.VlsAssistantMemory;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletResponse;
import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;

@RestController
@SaCheckLogin
@RequiredArgsConstructor
@RequestMapping("/vls/assistant/memory")
public class VlsAssistantMemoryController {
    private final VlsAssistantMemory memory;

    @GetMapping("/{id}")
    public R<List<String>> questions(@PathVariable String id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(memory.questions(id));
    }

    @PostMapping("/{id}/questions")
    public R<Boolean> recordQuestion(@PathVariable String id, @RequestBody JsonNode body, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        if (!body.isObject() || body.size() != 2 || !body.path("question").isTextual() || !body.path("requestId").isTextual()) {
            throw new ServiceException("仅接收本轮用户提问和请求编号。", 400);
        }
        return R.data(memory.rememberQuestion(id, body.get("question").textValue(), body.get("requestId").textValue()));
    }

    @DeleteMapping("/{id}")
    public R<Boolean> erase(@PathVariable String id) {
        memory.erase(id);
        return R.data(true);
    }
}
