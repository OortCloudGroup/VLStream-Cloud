/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.service;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.ruoyi.vlstream.test.modules.system.service.IFileUploadService;
import com.ruoyi.vlstream.test.vlstream.mapper.EventReportOutboxMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsEventManagementMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventReportOutbox;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class VlsEventReportApplicationServiceTest {

    @Test void deliveryProgressRequiresAVisibleEventAndConsistentUpstreamReceipt() throws Exception {
        EventReportOutboxMapper mapper = mock(EventReportOutboxMapper.class);
        VlsEventReportApplicationService service = new VlsEventReportApplicationService(null,null,mapper,null);
        org.junit.jupiter.api.Assertions.assertThrows(com.ruoyi.common.exception.ServiceException.class,
            () -> service.deliveryProgress("tenant-a",11L));
        setField(service,"tenantType","multi");
        EventReportOutboxMapper.DeliveryReceipt row = new EventReportOutboxMapper.DeliveryReceipt();
        when(mapper.readReceipt("tenant-a",11L)).thenReturn(java.util.Collections.singletonList(row));
        row.setRetryCount(4);
        for (String[] state : new String[][]{{"PENDING","等待上报"},{"PROCESSING","正在投递"},{"RETRY","4 次投递失败"},
            {"DEAD","自动重试已结束"},{"SUCCESS","无法确认"},{"","未查到"},{"OTHER","无法识别"}}) {
            row.setStatus(state[0]);
            org.junit.jupiter.api.Assertions.assertTrue(service.deliveryProgress("tenant-a",11L).contains(state[1]));
        }
        row.setReportFlag(1); row.setReportedAt(new java.util.Date()); row.setStatus("SUCCESS");
        org.junit.jupiter.api.Assertions.assertTrue(service.deliveryProgress("tenant-a",11L).contains("不能证明外部处置已完成"));
        row.setMissingPoint(1); row.setStatus("RETRY");
        org.junit.jupiter.api.Assertions.assertTrue(service.deliveryProgress("tenant-a",11L).contains("位置字段 point 不能为空"));
        row.setMissingPoint(0);
        row.setStorageUnavailable(1);
        org.junit.jupiter.api.Assertions.assertTrue(service.deliveryProgress("tenant-a",11L).contains("无法连接事件媒体存储"));
        org.junit.jupiter.api.Assertions.assertThrows(com.ruoyi.common.exception.ServiceException.class,
            () -> service.deliveryProgress("another",11L));
        when(mapper.readReceipt("tenant-a",11L)).thenReturn(java.util.Arrays.asList(row,row));
        org.junit.jupiter.api.Assertions.assertTrue(service.deliveryProgress("tenant-a",11L).contains("无法确认唯一"));
    }

	@Test
	void persistsEventAndOutboxForMultiTenantIngestion() throws Exception {
		IVlsEventManagementService eventService = mock(IVlsEventManagementService.class);
		VlsEventManagementMapper eventMapper = mock(VlsEventManagementMapper.class);
		EventReportOutboxMapper outboxMapper = mock(EventReportOutboxMapper.class);
		IFileUploadService fileUploadService = mock(IFileUploadService.class);
		VlsEventReportApplicationService service = new VlsEventReportApplicationService(
			eventService, eventMapper, outboxMapper, fileUploadService);
		setField(service, "tenantType", "multi");
		when(eventService.createEvent(any(EventManagement.class))).thenAnswer(invocation -> {
			EventManagement event = invocation.getArgument(0);
			event.setId(99L);
			return true;
		});
		when(outboxMapper.insert(any(EventReportOutbox.class))).thenReturn(1);

		DeviceInfo device = new DeviceInfo();
		device.setTenantId("tenant-a");
		device.setDeviceId("CAM-1");
		device.setDeviceName("camera");
		EventManagement event = new EventManagement();
		event.setReportDevice("CAM-1");
		event.setEventType("faceEvent");
		event.setEventDesc("face detected");
		event.setReportImg("vls-media://media-1");
		event.setMqttMessageId("message-1");
		event.setDeviceEventId("event-1");

		service.persistDeviceEvent(event, device);

		assertEquals("tenant-a", event.getTenantId());
		assertEquals(0, event.getIsReport());
		ArgumentCaptor<EventReportOutbox> captor = ArgumentCaptor.forClass(EventReportOutbox.class);
		verify(outboxMapper).insert(captor.capture());
		EventReportOutbox outbox = captor.getValue();
		assertEquals(99L, outbox.getEventId());
		assertEquals("tenant-a", outbox.getTenantId());
		assertEquals("vls-event:tenant-a:99", outbox.getIdempotencyKey());
		JSONObject payload = JSONUtil.parseObj(outbox.getPayloadJson());
		assertEquals("vls-media://media-1", payload.getJSONArray("pics").getStr(0));
		assertEquals("faceEvent", payload.getStr("item"));
		assertEquals("face detected", payload.getStr("describe"));
	}

	@Test
	void blankEventTypeUsesNameForItem() throws Exception {
		IVlsEventManagementService eventService = mock(IVlsEventManagementService.class);
		VlsEventManagementMapper eventMapper = mock(VlsEventManagementMapper.class);
		EventReportOutboxMapper outboxMapper = mock(EventReportOutboxMapper.class);
		VlsEventReportApplicationService service = new VlsEventReportApplicationService(
			eventService, eventMapper, outboxMapper, mock(IFileUploadService.class));
		setField(service, "tenantType", "multi");
		when(eventService.createEvent(any(EventManagement.class))).thenAnswer(invocation -> {
			EventManagement event = invocation.getArgument(0);
			event.setId(100L);
			return true;
		});
		when(outboxMapper.insert(any(EventReportOutbox.class))).thenReturn(1);

		DeviceInfo device = new DeviceInfo();
		device.setTenantId("tenant-a");
		device.setDeviceId("CAM-1");
		EventManagement event = new EventManagement();
		event.setReportDevice("CAM-1");
		event.setEventDesc("description without type");

		service.persistDeviceEvent(event, device);

		ArgumentCaptor<EventReportOutbox> captor = ArgumentCaptor.forClass(EventReportOutbox.class);
		verify(outboxMapper).insert(captor.capture());
		JSONObject payload = JSONUtil.parseObj(captor.getValue().getPayloadJson());
		assertEquals("description without type", payload.getStr("name"));
		assertEquals(payload.getStr("name"), payload.getStr("item"));
	}

	private void setField(Object target, String name, Object value) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
