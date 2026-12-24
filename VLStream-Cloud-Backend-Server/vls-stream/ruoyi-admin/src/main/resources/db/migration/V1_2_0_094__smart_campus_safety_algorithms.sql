-- Extend only the canonical school catalog. Tenant aliases keep their IDs and private data.
SET @campus_repo = (
    SELECT MIN(id) FROM vls_algorithm_repository
    WHERE tenant_id = '000000' AND shared_catalog_id = id AND name = '智慧校园'
      AND repository_type = 'basic' AND create_user IS NULL AND is_deleted = 0
);

-- A catalog entry is not a model archive. Never put remote weights into GPU file path fields.
INSERT INTO vls_algorithm
    (tenant_id, repository_id, name, category, description, image_url, input_format, output_format,
     is_system, catalog_seed, gpu_required, status, is_deleted, create_user, create_dept, create_time, update_time)
SELECT '000000', @campus_repo, seed.name, seed.category, seed.description, seed.image_url,
       IF(seed.category = 'speechWakeup', 'audio', 'image'), IF(seed.category = 'speechWakeup', 'event', 'json'),
       1, 1, 0, 1, 0, NULL, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM (
    SELECT '学生打架检测' AS name, 'detect' AS category, '教学楼、宿舍等区域识别疑似肢体冲突，结合连续画面复核。' AS description, 'builtin://algorithm-covers/city-management/街面肢体冲突.webp' AS image_url
    UNION ALL SELECT '校园霸凌预警', 'detect', '汇总疑似冲突线索，由值班人员回看确认，单帧无法判定欺凌。', NULL
    UNION ALL SELECT '攀爬围栏检测', 'detect', '围栏、栏杆附近上攀行为预警，需攀爬模型或人工复核。', NULL
    UNION ALL SELECT '天台闯入', 'detect', '在天台入口或危险区域画区，人员持续进入时告警。', NULL
    UNION ALL SELECT '人员摔倒', 'detect', '发现人员跌倒或倒地姿态，无需先检测到奔跑。', 'builtin://algorithm-covers/city-management/街面人员倒地.webp'
    UNION ALL SELECT '吸烟检测', 'detect', '教学楼、宿舍等禁烟区识别香烟或电子烟线索，需核实是否吸烟。', 'builtin://algorithm-covers/gas-station/违规抽烟.webp'
    UNION ALL SELECT '车辆检索', 'detect', '按车辆类别、摄像机和区域检索通行事件，车牌查车需另接识别服务。', NULL
    UNION ALL SELECT '车辆轨迹', 'detect', '在单路视频内跟踪车辆位置变化，跨镜关联需车牌或车辆重识别。', NULL
    UNION ALL SELECT '车辆违停', 'detect', '对禁停区内持续静止的车辆告警，正常驶过不触发。', 'builtin://algorithm-covers/community-park/车辆违停.webp'
    UNION ALL SELECT '通道堵塞', 'detect', '识别占用重点通道的静止车辆或物品，需选择可识别的障碍物类别。', 'builtin://algorithm-covers/community-park/消防通道占用.webp'
    UNION ALL SELECT '两轮电动车监测', 'detect', '在出入口和车库检测疑似电动车，普通自行车与摩托车须区分。', NULL
    UNION ALL SELECT '电动车违停', 'detect', '对电动车禁停区域内的持续驻留目标告警。', NULL
    UNION ALL SELECT '学生进入车库', 'detect', '发现车库内行人后核查学生身份，需校方授权信息或人工确认。', NULL
    UNION ALL SELECT '厨房抽烟', 'detect', '在后厨作业区发现香烟或电子烟线索后通知复核。', 'builtin://algorithm-covers/hazardous-production/非正规抽烟.webp'
    UNION ALL SELECT '未戴厨师帽', 'detect', '后厨头部未覆盖线索需核实，裸发检测不能判定帽型是否合规。', 'builtin://algorithm-covers/open-kitchen/厨师帽检测.webp'
    UNION ALL SELECT '未穿厨师服', 'detect', '按学校厨房着装规范检查工作服，需现场样本或人工复核。', 'builtin://algorithm-covers/open-kitchen/厨师服检测.webp'
    UNION ALL SELECT '未戴手套', 'detect', '检查厨房操作台附近是否出现裸手，留意遮挡和非操作人员。', 'builtin://algorithm-covers/open-kitchen/手套检测.webp'
    UNION ALL SELECT '非授权进入', 'detect', '厨房和值班室入口检测来人，是否授权须核对门禁或值班记录。', 'builtin://algorithm-covers/hazardous-production/区域入侵.webp'
    UNION ALL SELECT '非允许时段进入', 'detect', '按校方指定时段检查后厨和重点区域，支持跨夜布防。', NULL
    UNION ALL SELECT '鼠患检测', 'detect', '检查食堂、仓库和厨房地面是否有老鼠活动。', 'builtin://algorithm-covers/open-kitchen/鼠患检测.webp'
    UNION ALL SELECT '玩手机检测', 'detect', '检测厨房和值班室内手机持续出现的情况，由人工核实使用行为。', NULL
    UNION ALL SELECT '周界入侵', 'detect', '在校园围墙、围栏内侧标定警戒区，人员进入后留存抓拍与录像。', 'builtin://algorithm-covers/smart-construction/区域入侵.webp'
    UNION ALL SELECT '防欺凌关键词告警', 'speechWakeup', '隐蔽场所使用纯音频终端，听到求助词后由值班员核实。', NULL
    UNION ALL SELECT '校区标识牌破坏', 'detect', '对比标识牌完好状态，复核破损、涂改或移位线索。', 'builtin://algorithm-covers/city-management/宣传栏破损.webp'
    UNION ALL SELECT '草坪踩踏', 'detect', '标定草坪保护区，按行人落脚点持续进入触发预警。', NULL
    UNION ALL SELECT '公共物品破坏', 'detect', '对固定设施区域的持续变化留证，需排除遮挡、光照和正常维护。', NULL
    UNION ALL SELECT '人员离岗', 'detect', '值班区域连续无人达到设定时间时提醒，断流不计离岗。', 'builtin://algorithm-covers/hazardous-production/人员脱岗.webp'
    UNION ALL SELECT '睡岗检测', 'detect', '值班人员持续出现疑似睡眠姿态时提醒，需回看核实。', NULL
) seed
WHERE @campus_repo IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM vls_algorithm a
    WHERE a.tenant_id = '000000' AND a.repository_id = @campus_repo
      AND a.name = seed.name AND a.is_deleted = 0
);

-- Preserve descriptions edited by site administrators and all original associations.
UPDATE vls_algorithm a
JOIN (
    SELECT '异常聚集' AS name, '人员聚集达到区域人数和持续时间阈值时告警。' AS description
    UNION ALL SELECT '烟火检测', '检查校门、停车场、地库等区域的明火与烟雾，可单选火焰类别。'
    UNION ALL SELECT '奔跑摔倒', '关注奔跑中摔倒的行为，需时序复核。单独检测倒地可选人员摔倒。'
    UNION ALL SELECT '翻越围墙', '关注人员越过围墙的行为，人员靠近不代表已经翻越。'
    UNION ALL SELECT '人员徘徊', '在重点区域持续停留达到阈值后提示复核。'
    UNION ALL SELECT '人脸识别', '依赖经授权的人脸库和比对服务。普通人员检测不提供身份。'
) seed ON seed.name = a.name
SET a.description = seed.description, a.update_time = CURRENT_TIMESTAMP
WHERE a.tenant_id = '000000' AND a.repository_id = @campus_repo AND a.is_deleted = 0
  AND a.catalog_seed = 1 AND a.is_system = 1 AND a.create_user IS NULL
  AND NULLIF(TRIM(a.description), '') IS NULL;

UPDATE vls_algorithm_repository
SET algorithm_count = (SELECT COUNT(*) FROM vls_algorithm WHERE repository_id = @campus_repo AND is_deleted = 0)
WHERE id = @campus_repo AND shared_catalog_id = id AND tenant_id = '000000';
