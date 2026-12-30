package com.ruoyi.vlstream.test.vlstream.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.oss.core.OssClient;
import com.ruoyi.vlstream.test.vlstream.controller.VlsDeviceMediaController;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsDeviceMediaUploadMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceMediaUpload;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@Tag("dev")
class EventMediaAccessTest {
    private static final String BASE = "https://vls.example.org:2443/bus/apaas-vls-server";
    private static final String PATH = "/vlsDeviceMedia/public/content";
    private final Map<String, String> cache = new HashMap<>();
    private final VlsDeviceMediaUploadMapper mapper = mock(VlsDeviceMediaUploadMapper.class);
    private final OssClient oss = mock(OssClient.class);
    private final DeviceMediaUpload media = new DeviceMediaUpload();
    private final DeviceMediaUploadService service = new DeviceMediaUploadService();
    private EventMediaAccess access;
    private long ttl;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "synthetic"), DeviceMediaUpload.class);
        RedissonClient redis = mock(RedissonClient.class);
        when(redis.getBucket(anyString(), eq(StringCodec.INSTANCE))).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            RBucket<String> bucket = mock(RBucket.class);
            doAnswer(call -> {
                ttl = call.getArgument(1);
                cache.put(key, call.getArgument(0));
                return null;
            }).when(bucket).set(anyString(), anyLong(), eq(TimeUnit.SECONDS));
            when(bucket.get()).thenAnswer(call -> cache.get(key));
            return bucket;
        });
        access = spy(new EventMediaAccess(redis, new ObjectMapper(), mapper));
        doReturn(oss).when(access).storage("historical-store");
        ReflectionTestUtils.setField(service, "viewBaseUrl", BASE + "/");
        ReflectionTestUtils.setField(service, "mediaAccess", access);
        ReflectionTestUtils.setField(service, "uploadMapper", mapper);
        media.setMediaId("original-id");
        media.setTenantId("tenant-a");
        media.setBoundEventMessageId("cloud-ai:alarm");
        media.setObjectKey("private/original.jpg");
        media.setFileSize(8L);
        media.setOssConfigKey("historical-store");
        media.setSha256("original-digest");
        media.setContentType("image/jpeg");
        media.setUploadStatus("BOUND");
        when(mapper.selectOne(any())).thenAnswer(call -> {
            assertEquals("tenant-a", TenantContextHolder.getTenantId());
            return media;
        });
        TenantContextHolder.setTenantId("tenant-a");
    }

    @AfterEach void clear() { TenantContextHolder.clear(); }

    private String issue(boolean download) {
        String url = service.getPrivateViewUrl(media.getMediaId(), 300, download);
        assertTrue(url.startsWith(BASE + PATH + "?ticket="));
        String id = url.substring(url.indexOf('=') + 1);
        assertTrue(id.matches("[a-f0-9]{32}"));
        assertEquals(300, ttl);
        TenantContextHolder.clear();
        return id;
    }

    private MockHttpServletResponse read(String id, String range) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", PATH);
        if (range != null) request.addHeader("Range", range);
        MockHttpServletResponse response = new MockHttpServletResponse();
        access.serve(id, request, response);
        return response;
    }

    @Test void browserCanReadOldImageAndHeadWithoutStorageOrSessionCredentials() throws Exception {
        String id = issue(false);
        VlsDeviceMediaController controller = new VlsDeviceMediaController();
        ReflectionTestUtils.setField(controller, "mediaAccess", access);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        MockHttpServletResponse metadata = mvc.perform(head(PATH).param("ticket", id)).andReturn().getResponse();
        assertEquals(200, metadata.getStatus());
        assertEquals(8, metadata.getContentLengthLong());
        assertEquals(0, metadata.getContentAsByteArray().length);
        verifyNoInteractions(oss);
        byte[] jpeg = { -1, -40, -1, 0, 1, 2, -1, -39 };
        when(oss.getObjectContent("private/original.jpg", 0, 7)).thenReturn(new ByteArrayInputStream(jpeg));
        MockHttpServletResponse result = mvc.perform(get(PATH).param("ticket", id)
            .param("objectKey", "unrelated").param("tenantId", "tenant-b")).andReturn().getResponse();
        assertEquals(200, result.getStatus());
        assertEquals("image/jpeg", result.getContentType());
        assertEquals("private, no-store", result.getHeader("Cache-Control"));
        assertEquals("nosniff", result.getHeader("X-Content-Type-Options"));
        assertArrayEquals(jpeg, result.getContentAsByteArray());
        assertNull(TenantContextHolder.getTenantId());
    }

    @Test void mp4UsesVerifiedBytesAndAllowsRepeatedSeeks() throws Exception {
        media.setContentType("video/mp4");
        media.setObjectKey("private/video.mp4");
        String id = issue(false);
        when(oss.getObjectContent("private/video.mp4.verified.mp4", 2, 4)).thenReturn(new ByteArrayInputStream(new byte[]{2,3,4}));
        when(oss.getObjectContent("private/video.mp4.verified.mp4", 6, 7)).thenReturn(new ByteArrayInputStream(new byte[]{6,7}));
        MockHttpServletResponse middle = read(id, "bytes=2-4");
        assertEquals(206, middle.getStatus());
        assertEquals("bytes 2-4/8", middle.getHeader("Content-Range"));
        assertEquals("bytes", middle.getHeader("Accept-Ranges"));
        assertEquals(3L, middle.getContentLengthLong());
        assertEquals("video/mp4", middle.getContentType());
        assertNull(middle.getHeader("Content-Disposition"));
        assertArrayEquals(new byte[]{2,3,4}, middle.getContentAsByteArray());
        assertArrayEquals(new byte[]{6,7}, read(id, "bytes=-2").getContentAsByteArray());
        verify(oss, never()).getObjectContent(eq("private/video.mp4"), anyLong(), anyLong());
    }

    @Test void downloadUsesAttachmentAndCapsOpenEndedRangeAtTwoMiB() throws Exception {
        media.setContentType("video/mp4");
        media.setFileSize(80_000_000L);
        String id = issue(true);
        when(oss.getObjectContent(anyString(), eq(100L), eq(2097251L)))
            .thenReturn(new ByteArrayInputStream(new byte[2097152]));
        MockHttpServletResponse result = read(id, "bytes=100-");
        assertEquals("bytes 100-2097251/80000000", result.getHeader("Content-Range"));
        assertEquals(2097152L, result.getContentLengthLong());
        assertTrue(result.getHeader("Content-Disposition").startsWith("attachment"));
    }

    @Test void invalidOrMultipleRangesNeverReadTheObject() throws Exception {
        String id = issue(false);
        for (String range : new String[]{"bytes=8-", "bytes=3-1", "data=1-2", "bytes=-0", "bytes=0-1,4-7"}) {
            MockHttpServletResponse result = read(id, range);
            assertEquals(416, result.getStatus(), range);
            assertEquals("bytes */8", result.getHeader("Content-Range"));
        }
        verifyNoInteractions(oss);
    }

    @Test void rejectsExpiredForgedOrMissingTicketsAndNeverTrustsAnotherTenant() throws Exception {
        String id = issue(false);
        TenantContextHolder.setTenantId("tenant-b");
        assertEquals(404, read(id, null).getStatus());
        assertEquals("tenant-b", TenantContextHolder.getTenantId());
        TenantContextHolder.clear();
        cache.clear();
        for (String expired : new String[]{id, null, "original-id", id + "1"}) assertEquals(404, read(expired, null).getStatus());
        verify(mapper, times(1)).selectOne(any());
        verifyNoInteractions(oss);
    }

    @Test void changedMediaOrLostBindingInvalidatesOutstandingTickets() throws Exception {
        String id = issue(false);
        media.setObjectKey("changed.jpg");
        assertEquals(404, read(id, null).getStatus());
        media.setObjectKey("private/original.jpg");
        media.setUploadStatus("ISSUED");
        assertEquals(404, read(id, null).getStatus());
        assertThrows(ServiceException.class, () -> access.issue(BASE, media, 300, false));
        media.setUploadStatus("BOUND");
        media.setTenantId("tenant-b");
        assertEquals(404, read(id, null).getStatus());
        assertNull(TenantContextHolder.getTenantId());
        verifyNoInteractions(oss);
    }

    @Test void listUsesSameAccessPathAndStorageErrorsStayPrivate() throws Exception {
        when(mapper.selectList(any())).thenReturn(Collections.singletonList(media));
        String url = service.getPrivateViewUrls("tenant-a", Collections.singletonList("original-id"), 300)
            .get("original-id");
        assertTrue(url.startsWith(BASE + PATH + "?ticket="));
        when(oss.getObjectContent(anyString(), anyLong(), anyLong())).thenThrow(new IllegalStateException("secret detail"));
        MockHttpServletResponse result = read(url.substring(url.indexOf('=') + 1), null);
        assertEquals(502, result.getStatus());
        assertEquals(0, result.getContentAsByteArray().length);
        assertEquals("tenant-a", TenantContextHolder.getTenantId());
    }
}
