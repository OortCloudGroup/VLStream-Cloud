package com.ruoyi.vlstream.test.vlstream.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.data.DataManagementService;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmTrainingStatusEnum;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.Algorithm;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmAnnotation;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmModelVO;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmTrainingVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmRepository;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Only explicit, scoped reads are callable. All returned prose is derived from service results. */
@Service
@RequiredArgsConstructor
public class VlsAssistantDataTools {
    static final int LIST_LIMIT = 20;
    private final AssistantDeviceDirectory devices;
    private final AssistantEventQuery events;
    private final AlgorithmCatalogService algorithms;
    private final DataManagementService datasets;
    private final IVlsAlgorithmTrainingService training;
    private final IVlsAlgorithmModelService models;
    private final VlsAssistantAdministrationTools administration;
    private final AssistantOperationalDirectory directory;

    public String execute(String tool, String scope, String keyword) {
        if (StringUtils.isBlank(keyword)) return execute(tool, scope);
        StpUtil.checkLogin();
        CloudAiService.tenant();
        if (!("device_stats".equals(tool) || "device_list".equals(tool)) || keyword.trim().length() > 100) {
            throw new ServiceException("设备关键词最长 100 字，仅支持设备查询", 422);
        }
        allow(scope, "all", "online", "offline", "unknown");
        return devices.search(scope, keyword.trim(), "device_list".equals(tool));
    }

    public String execute(String tool, String scope) {
        StpUtil.checkLogin();
        CloudAiService.tenant();
        boolean list = tool != null && tool.endsWith("_list");
        int size = list ? LIST_LIMIT : 1;
        if (tool == null) throw new ServiceException("未识别业务查询", 422);
        switch (tool) {
            case "session_identity": allow(scope, "all"); return directory.identity();
            case "authorized_menu_list": allow(scope, "all"); return directory.menus();
            case "compute_market_list": allow(scope, "all"); return directory.resources();
            case "platform_thing_models": allow(scope, "all"); return directory.definitions(false);
            case "platform_parsers": allow(scope, "all"); return directory.definitions(true);
            case "cloud_scene_list": allow(scope, "all"); return directory.cloud("scene");
            case "cloud_task_list": allow(scope, "all"); return directory.cloud("task");
            case "cloud_run_list": allow(scope, "all"); return directory.cloud("run");
            case "review_task_list": return directory.reviews(scope);
            case "category_list":
                allow(scope, "all");
                StpUtil.checkPermission("vls:menu:algorithm-management");
                List<AlgorithmRepository> categories = algorithms.categories();
                List<AlgorithmRepository> shown = categories.subList(0, Math.min(categories.size(), LIST_LIMIT));
                VlsAssistantMemory.capture(tool, shown.stream().map(row -> String.valueOf(row.getId())).collect(Collectors.toList()));
                return "可见算法分类共 " + categories.size() + " 个。\n列出 " + shown.size() + " 项\n"
                    + shown.stream().map(row -> display(row.getName())).collect(Collectors.joining("\n"));
            case "device_stats":
            case "device_list":
                allow(scope, "all", "online", "offline", "unknown");
                return devices.answer(scope, list);
            case "event_stats":
            case "event_list":
                allow(scope, "all", "today", "yesterday", "week", "today_offline");
                StpUtil.checkPermission("active-safety:events:list");
                return events.answer(scope, list);
            case "algorithm_stats":
            case "algorithm_list":
                allow(scope, "all");
                StpUtil.checkPermission("vls:menu:algorithm-management");
                return describe("算法管理", "个算法", algorithms.algorithmPage(null, null, null, 1, size), list, Algorithm::getName);
            case "dataset_stats":
            case "dataset_list":
                allow(scope, "all");
                StpUtil.checkPermissionOr("vls:menu:data-management", "vls:menu:smart-annotation");
                IPage<AlgorithmAnnotation> projects = datasets.projects(null, 1, size, false, false);
                if (list) VlsAssistantMemory.capture(tool, projects.getRecords().stream()
                    .map(row -> row.getId() == null ? null : row.getId().toString()).collect(Collectors.toList()));
                return describe("数据管理", "个数据集项目", projects, list, AlgorithmAnnotation::getAnnotationName);
            case "training_stats":
            case "training_list":
                allow(scope, "all", "pending", "training", "completed", "failed", "stop");
                StpUtil.checkPermission("vls:menu:algorithm-training");
                AlgorithmTrainingVO filter = new AlgorithmTrainingVO();
                String trainingLabel = "项训练任务";
                if (!"all".equals(scope)) {
                    AlgorithmTrainingStatusEnum state = AlgorithmTrainingStatusEnum.valueOf(scope);
                    filter.setTrainStatus(state);
                    trainingLabel = "项训练任务（" + state.getDescription() + "）";
                }
                return describe("算法训练", trainingLabel, training.selectVlsAlgorithmTrainingPage(new Page<>(1, size), filter), list, AlgorithmTrainingVO::getTaskName);
            case "model_stats":
            case "model_list":
                allow(scope, "all");
                StpUtil.checkPermissionOr("vls:menu:algorithm-model", "vls:menu:algorithm-training", "vls:menu:legacy-device-management");
                return describe("算法模型", "个算法模型", models.selectVlsAlgorithmModelPage(new Page<>(1, size), new AlgorithmModelVO()), list, AlgorithmModelVO::getModelName);
            case "user_count":
            case "role_count":
            case "department_count":
            case "work_order_list":
            case "work_order_count":
                return administration.execute(tool, scope);
            default:
                throw new ServiceException("此业务查询尚未接入", 422);
        }
    }

    static void allow(String scope, String... choices) {
        if (!Arrays.asList(choices).contains(scope)) throw new ServiceException("不支持这个业务筛选条件", 422);
    }

    private static <T> String describe(String source, String unit, IPage<T> page, boolean list, Function<T, String> name) {
        String result = "你当前可见 " + page.getTotal() + " " + unit + "。";
        if (list && !page.getRecords().isEmpty()) {
            result += "\n列出 " + page.getRecords().size() + " 项\n" + page.getRecords().stream()
                .map(name).map(VlsAssistantDataTools::display).collect(Collectors.joining("\n"));
        }
        return result + "\n来源：" + source;
    }

    static String display(Object value) {
        if (value == null) return "未提供";
        return StringUtils.abbreviate(StringUtils.defaultIfBlank(StringUtils.normalizeSpace(value.toString()), "未提供"), 160);
    }
}
