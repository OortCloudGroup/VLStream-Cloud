package com.ruoyi.vlstream.test.vlstream.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Bridge to the single-tenant active-safety event list supplied by the web module. */
public interface VlsAssistantLocalEvents {
    Map<String, Object> page(LocalDate firstDay, LocalDate lastDay, List<String> deviceIds, int size);
}
