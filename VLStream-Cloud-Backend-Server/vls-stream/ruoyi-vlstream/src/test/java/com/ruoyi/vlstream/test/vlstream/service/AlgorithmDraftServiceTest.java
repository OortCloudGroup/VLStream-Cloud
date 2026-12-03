/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.controller.VlsAlgorithmFormController;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmCategoryEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Tag("dev")
class AlgorithmDraftServiceTest {
    private final LlmSystemProviderService providers = mock(LlmSystemProviderService.class);
    private final OpenAiVisionClient chat = mock(OpenAiVisionClient.class);
    private final AlgorithmDraftService drafts = new AlgorithmDraftService(providers, chat);
    private final AlgorithmFormService forms = mock(AlgorithmFormService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new VlsAlgorithmFormController(forms, drafts)).build();
    private final LlmProvider provider = new LlmProvider();

    @Test
    void returnsBothPreviewFieldsUsingTheAuthorizedProviderWithoutSaving() throws Exception {
        when(providers.requireAuthorized()).thenReturn(provider);
        when(chat.generateAlgorithmDraft(eq(provider), anyString(), anyString())).thenReturn(
            "```json\n{\"description\":\"Detects helmets.\",\"cover\":{\"background\":\"#123456\",\"shapes\":["
                + "[\"rect\",\"#FFAA88\",10,20,100,50],[\"ellipse\",\"#FFFFFF\",80,30,35,30]]}}\n```");
        mvc.perform(post("/vlsAlgorithm/form/generate").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  Helmet detection  \",\"category\":\"detect\",\"description\":\"existing notes\",\"language\":\"en-US\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.description").value("Detects helmets."))
            .andExpect(jsonPath("$.data.imageBase64").value(org.hamcrest.Matchers.startsWith("iVBORw0KGgo")))
            .andExpect(jsonPath("$.data.imageMimeType").value("image/png"))
            .andExpect(jsonPath("$.data.cover").doesNotExist());
        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(chat).generateAlgorithmDraft(eq(provider), anyString(), input.capture());
        JsonNode fields = new ObjectMapper().readTree(input.getValue());
        assertEquals("Helmet detection", fields.get("name").asText());
        assertEquals(AlgorithmCategoryEnum.detect.getDescription(), fields.get("category").asText());
        assertEquals("existing notes", fields.get("description").asText());
        assertEquals("en-US", fields.get("language").asText());
        verifyNoInteractions(forms);
    }

    @Test
    void invalidFieldsDoNotCallTheProvider() throws Exception {
        for (String input : new String[]{"{\"name\":\" \",\"category\":\"detect\"}",
            "{\"name\":\"helmet\"}", "{\"name\":\"helmet\",\"category\":\"unsupported\"}"}) {
            mvc.perform(post("/vlsAlgorithm/form/generate").contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(providers, chat, forms);
    }

    @Test
    void requiresAlgorithmManagementPermissionAndCurrentProviderAuthorization() throws Exception {
        SaCheckPermission permission = VlsAlgorithmFormController.class.getMethod("generate", AlgorithmDraftService.Request.class)
            .getAnnotation(SaCheckPermission.class);
        assertArrayEquals(new String[]{"vls:menu:algorithm-management"}, permission.value());
        when(providers.requireAuthorized()).thenThrow(new ServiceException("请先授权"));
        assertThrows(ServiceException.class, () -> drafts.generate(new AlgorithmDraftService.Request()));
        verifyNoInteractions(chat, forms);
    }

    @Test
    void rejectsMalformedOrIncompleteDrafts() {
        when(providers.requireAuthorized()).thenReturn(provider);
        AlgorithmDraftService.Request request = new AlgorithmDraftService.Request();
        request.setName("helmet");
        request.setCategory(AlgorithmCategoryEnum.detect);
        for (String answer : new String[]{"not json", "{\"description\":\"ok\"}",
            "{\"description\":{},\"cover\":{}}", "{} {}"}) {
            when(chat.generateAlgorithmDraft(eq(provider), anyString(), anyString())).thenReturn(answer);
            assertThrows(ServiceException.class, () -> drafts.generate(request));
        }
        verifyNoInteractions(forms);
    }
}
