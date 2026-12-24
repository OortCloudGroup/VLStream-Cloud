<template>
  <div class="data-page" :class="{ 'tool-page': tool }" v-loading="loading">
    <el-tabs v-if="!tool" v-model="pageView" class="dataset-top-tabs" @tab-change="changePageView">
      <el-tab-pane :label="$tp('数据集')" name="datasets" /><el-tab-pane :label="$tp('数据来源')" name="sources" />
    </el-tabs>
    <DatasetSources v-if="pageView === 'sources'" @use-source="useSource" />
    <template v-if="pageView === 'datasets'">
    <header v-if="tool" class="page-heading tool-heading">
      <div>
        <h2>{{ $tp(route.meta.title) }}</h2>
        <p>{{ $tp(route.meta.hint) }}</p>
      </div>
      <div v-if="project" class="dataset-context">
        <el-link type="primary" :title="project.annotationName" @click="router.push({ path: '/data-management', query: { dataset: project.id } })">
          <span>{{ project.annotationName }}</span>
        </el-link>
        <el-button @click="back">{{ $tp('切换数据集') }}</el-button>
      </div>
    </header>
    <header v-else class="page-heading">
      <div>
        <el-button v-if="project" link @click="back">{{ $tp('← 返回数据集') }}</el-button>
        <h2>{{ project ? project.annotationName : $tp('数据集管理') }}</h2>
        <p>{{ project ? `${project.projectCode || $tp('历史数据集')} · ${typeName(project.annotationType)}` : $tp('导入图片、视频、音频与标注数据，管理数据来源和数据集版本。') }}</p>
      </div>
      <div class="actions">
        <template v-if="project">
          <el-button @click="openProject(project)">{{ $tp('数据集设置') }}</el-button>
          <el-button @click="annotate()">{{ $tp('进入标注') }}</el-button>
          <el-button v-if="!isAudioProject" @click="router.push({ path: '/smart-annotation', query: { dataset: project.id } })">{{ $tp('智能标注') }}</el-button>
          <el-button type="primary" @click="openImport">{{ $tp('导入样本') }}</el-button>
        </template>
        <el-button v-else type="primary" @click="openProject()">{{ $tp('新建数据集') }}</el-button>
      </div>
    </header>

    <DataWorkflowGuide v-if="!tool && !isAudioProject" :can-annotate="true" :has-project="Boolean(project)" :disabled="busy" @navigate="navigateWorkflow" />

    <template v-if="!project">
      <div class="filters">
        <strong v-if="tool">{{ $tp('选择数据集') }}</strong>
        <el-input v-model="projectQuery.keyword" clearable :placeholder="$tp('数据集名称或编号')" @keyup.enter="searchProjects" @clear="searchProjects" />
        <el-button @click="searchProjects">{{ $tp('搜索') }}</el-button>
        <el-button v-if="tool" link type="primary" @click="router.push('/data-management')">{{ $tp('数据集管理') }}</el-button>
      </div>
      <el-table :data="projects" stripe :empty-text="$tp('暂无数据集，点击右上角新建数据集开始导入数据')">
        <el-table-column prop="annotationName" :label="$tp('数据集名称')" min-width="180"><template #default="{ row }"><el-link type="primary" @click="enter(row)">{{ row.annotationName }}</el-link></template></el-table-column>
        <el-table-column prop="projectCode" :label="$tp('数据集编号')" min-width="150" show-overflow-tooltip />
        <el-table-column :label="$tp('标注配置')" width="160"><template #default="{ row }"><el-tag size="small" :type="isAudioAnnotationType(row.annotationType) ? 'success' : 'info'">{{ $tp(isAudioAnnotationType(row.annotationType) ? '音频' : '视频') }}</el-tag> {{ typeName(row.annotationType) }}</template></el-table-column>
        <el-table-column v-if="tool" prop="totalCount" :label="$tp('样本数')" width="100" align="right" />
        <el-table-column v-if="tool" prop="annotatedCount" :label="$tp('已标注')" width="100" align="right" />
        <el-table-column v-else prop="remark" :label="$tp('数据集说明')" min-width="200" show-overflow-tooltip />
        <el-table-column prop="createTime" :label="$tp('创建时间')" width="170" />
        <el-table-column :label="$tp('操作')" :width="tool ? 125 : 340" fixed="right">
          <template #default="{ row }">
            <el-button v-if="tool" link type="primary" @click="enter(row)">{{ $tp('选择数据集') }}</el-button>
            <template v-else>
              <FeaturedPublishActions kind="dataset" :id="row.id" :name="row.annotationName" />
              <el-button link type="primary" @click="enter(row)">{{ $tp('管理数据') }}</el-button>
              <el-button link @click="openProject(row)">{{ $tp('编辑') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="projectQuery.page" :page-size="20" :total="projectTotal" layout="total, prev, pager, next" @current-change="loadProjects" />
    </template>

    <el-alert v-else-if="tool && isAudioProject" :closable="false" type="info" :title="$tp('此工具仅支持视觉数据集，请返回选择其他数据集。')" />
    <template v-else-if="tool === 'synthetic'">
      <SampleActions ref="sampleActions" :dataset-id="project.id" focus="synthetic" @review="showReviews" />
      <SyntheticReview standalone :key="reviewKey" :dataset-id="String(project.id)" @upload="sampleActions?.openSynthetic()" />
    </template>
    <IterationAnalysis v-else-if="tool === 'quality' || tool === 'effects'" :dataset-id="project.id"
      :can-train="canTraining" :effects-only="tool === 'effects'" />
    <template v-else>
      <div v-if="!tool" class="stat-grid">
        <div v-for="item in summaryCards" :key="item.label" class="stat-card"><span>{{ item.label }}</span><strong>{{ item.value }}</strong></div>
      </div>
      <el-tabs ref="workspaceTabs" v-model="tab" :class="{ 'tool-samples': tool }">
        <el-tab-pane :label="$tp('样本管理')" name="samples">
          <div class="filters sample-filters">
            <el-input v-model="query.keyword" clearable :placeholder="$tp('样本名称')" @keyup.enter="search" />
            <el-input v-model="query.tag" clearable :placeholder="$tp('标签或标注类别（精确匹配）')" @keyup.enter="search" />
            <el-select v-model="query.source" clearable :placeholder="$tp('来源')"><el-option v-for="source in stats.sources || []" :key="source" :label="source" :value="source" /></el-select>
            <el-select v-model="query.mediaType" clearable :placeholder="$tp('文件类型')"><el-option v-if="isAudioProject" :label="$tp('音频')" value="audio" /><template v-else><el-option :label="$tp('图片')" value="image" /><el-option :label="$tp('视频')" value="video" /></template></el-select>
            <el-select v-model="query.returnKind" clearable :placeholder="$tp('回流类型')"><el-option v-for="(label, value) in returnKinds" :key="value" :label="$tp(label)" :value="value" /></el-select>
            <el-select v-model="query.qualityStatus" clearable :placeholder="$tp('样本质量')"><el-option v-for="(label, value) in qualityNames" :key="value" :label="$tp(label)" :value="value" /></el-select>
            <el-select v-model="query.annotationStatus" clearable :placeholder="$tp('标注状态')"><el-option :label="$tp('已标注')" value="annotated" /><el-option :label="$tp('未标注')" value="unannotated" /></el-select>
            <el-select v-model="query.datasetSplit" clearable :placeholder="$tp('所属数据集')"><el-option v-for="(label, value) in splitNames" :key="value" :label="$tp(label)" :value="value" /></el-select>
            <el-button type="primary" @click="search">{{ $tp('查询') }}</el-button><el-button @click="resetSearch">{{ $tp('重置') }}</el-button>
          </div>
          <div class="sample-toolbar actions">
            <span>{{ $tp('已选') }} {{ selected.length }} {{ $tp('项') }}</span>
            <SampleActions v-if="!isAudioProject" ref="sampleActions" :key="project.id" :dataset-id="project.id" :selected="selected" :busy="busy" :focus="tool"
              @changed="run(refresh)" @review="showReviews" />
            <el-button v-if="!tool" :disabled="!selected.length || busy" type="danger" plain @click="batchAction">{{ $tp('批量删除') }}</el-button>
            <el-button v-if="!tool" :disabled="busy" @click="downloadSamples">{{ selected.length ? $tp('导出已选') : $tp('导出筛选结果') }}</el-button>
          </div>
          <el-table :data="samples" row-key="id" stripe @selection-change="selected = $event" :empty-text="$tp(isAudioProject ? '暂无匹配音频' : emptySamplesText)">
            <el-table-column type="selection" width="45" />
            <el-table-column :label="$tp('样本')" min-width="230"><template #default="{ row }"><div class="sample-name">
              <el-image v-if="row.mediaType === 'image' && row.previewUrl" :src="row.previewUrl" fit="cover" @click="showSample(row)"><template #error><span class="media-icon">{{ $tp('图片') }}</span></template></el-image>
              <el-tag v-else-if="row.mediaType === 'audio'" type="success">♫ {{ $tp('音频') }}</el-tag>
              <span v-else class="media-icon">{{ row.mediaType === 'video' ? $tp('视频') : $tp('图片') }}</span>
              <div><el-link type="primary" @click="showSample(row)">{{ row.imageName }}</el-link><small><template v-if="row.mediaType === 'audio'">{{ audioMetadata(row) }} · </template>{{ fileSize(row.fileSize) }} <template v-if="row.mediaWidth"> · {{ row.mediaWidth }}×{{ row.mediaHeight }}</template></small></div>
            </div></template></el-table-column>
            <el-table-column :label="$tp('来源')" min-width="130" show-overflow-tooltip>
              <template #default="{ row }">{{ row.sampleSource }}<el-tag v-if="row.returnKind" size="small" class="tag">{{ $tp(returnKinds[row.returnKind]) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="$tp('样本质量')" width="105"><template #default="{ row }">
              <el-button v-if="row.mediaType === 'image' || row.mediaType === 'audio'" link :type="row.qualityStatus === 'low' ? 'warning' : 'primary'" @click="showSample(row)">{{ $tp(qualityNames[row.qualityStatus] || '待审核') }}</el-button>
              <span v-else>—</span>
            </template></el-table-column>
            <el-table-column :label="$tp('标签 / 类别')" min-width="160"><template #default="{ row }"><el-tag v-for="label in [...new Set([...(row.tags || []), ...(row.labels || [])])]" :key="label" size="small" class="tag">{{ label }}</el-tag><span v-if="!row.tags?.length && !row.labels?.length">—</span></template></el-table-column>
            <el-table-column :label="$tp('标注')" width="100"><template #default="{ row }">{{ row.annotationCount ? $tp('{value0} 个标注', { value0: row.annotationCount }) : $tp('未标注') }}</template></el-table-column>
            <el-table-column :label="$tp('数据集')" width="100"><template #default="{ row }">{{ $tp(splitNames[row.datasetSplit]) || $tp('未划分') }}</template></el-table-column>
            <el-table-column :label="$tp('操作')" :width="tool ? 115 : 195" fixed="right"><template #default="{ row }"><el-button link type="primary" @click="showSample(row)">{{ $tp('查看 / 编辑') }}</el-button><el-button v-if="row.mediaType === 'audio'" link type="primary" @click="annotate(row.id)">{{ $tp('编辑标注') }}</el-button><el-button v-if="!isAudioProject && row.mediaType === 'video'" link type="primary" :disabled="busy" @click="openVideoFrames(row)">{{ $tp('视频切图') }}</el-button></template></el-table-column>
          </el-table>
          <el-pagination v-model:current-page="query.page" v-model:page-size="query.size" :page-sizes="[20, 50, 100]" :total="sampleTotal" layout="total, sizes, prev, pager, next" @current-change="run(loadSamples)" @size-change="search" />
        </el-tab-pane>
        <el-tab-pane v-if="!tool && !isAudioProject" :label="$tp('合成样本审核')" name="synthetic">
          <SyntheticReview v-if="tab === 'synthetic'" :key="reviewKey" :dataset-id="String(project.id)"
            @upload="sampleActions?.openSynthetic()" @changed="run(refresh)" />
        </el-tab-pane>
        <el-tab-pane v-if="!tool && !isAudioProject" :label="$tp('质量与增强效果')" name="analysis">
          <IterationAnalysis v-if="tab === 'analysis'" :dataset-id="project.id" :can-train="canTraining" />
        </el-tab-pane>
        <el-tab-pane v-if="!tool" :label="$tp('数据集划分与版本')" name="versions">
          <div class="dataset-intro"><div><h3>{{ $tp('训练集与验证集') }}</h3><p>{{ $tp(isAudioProject ? '仅划分符合条件且已有标注的音频，相同内容不会分入两个集合。' : '仅划分满足条件且已有标注的图片。视频保留为原始素材；相同文件内容不会分入两个集合。') }}</p></div><div class="actions">
            <el-button type="primary" :disabled="busy" @click="openSplit">{{ $tp('划分数据集') }}</el-button><el-button :disabled="busy" @click="versionDialog = true">{{ $tp('保存当前版本') }}</el-button>
            <el-button v-if="!isAudioProject" :disabled="busy" @click="publish">{{ $tp('生成训练包') }}</el-button>
            <el-button v-if="!isAudioProject" :loading="reviewingGenerationReport" @click="reviewGenerationReport">{{ $tp('查看生成检查') }}</el-button>
          </div></div>
          <el-table :data="stats.distribution || []" :empty-text="$tp('尚无标注类别，请先在标注页面维护标签和标注')">
            <el-table-column prop="name" :label="$tp('类别')" /><el-table-column prop="total" :label="$tp('样本数')" /><el-table-column prop="train" :label="$tp('训练集')" /><el-table-column prop="val" :label="$tp('验证集')" />
          </el-table>
          <p class="hint">{{ $tp('多类别样本会在对应类别分别计数；分层划分按首个类别分组，小类别的实际比例可能有取整差异。') }}</p>
          <h3>{{ $tp('版本记录') }}</h3>
          <el-table :data="versions" stripe :empty-text="$tp('暂无版本，可保存当前状态或划分数据集自动生成版本')">
            <el-table-column :label="$tp('版本')" width="80"><template #default="{ row }">V{{ row.versionNumber }}</template></el-table-column>
            <el-table-column prop="versionName" :label="$tp('名称')" min-width="160" /><el-table-column prop="sampleCount" :label="$tp('样本')" width="80" />
            <el-table-column prop="trainCount" :label="$tp('训练')" width="80" /><el-table-column prop="validationCount" :label="$tp('验证')" width="80" />
            <el-table-column prop="createTime" :label="$tp('创建时间')" width="170" /><el-table-column prop="description" :label="$tp('说明')" min-width="150" show-overflow-tooltip />
            <el-table-column :label="$tp('操作')" width="245"><template #default="{ row }"><el-button link type="primary" @click="viewVersion(row)">{{ $tp('查看') }}</el-button><el-button link @click="openCompare(row)">{{ $tp('对比') }}</el-button><el-button link @click="downloadVersion(row)">{{ $tp('导出') }}</el-button><el-button link type="warning" :disabled="busy" @click="restore(row)">{{ $tp('回退') }}</el-button></template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
      <DatasetImportHistory v-if="!tool" v-show="tab === 'samples' || tab === 'versions'" ref="datasetHistory" :dataset-id="project.id" @completed="run(refresh)" />
    </template>

    </template>

    <el-dialog v-model="workflowProjectDialog" :title="$tp('选择数据集 · {value0}', { value0: $tp(workflowActionNames[workflowAction]) || '' })" width="700px" :close-on-click-modal="false">
      <p class="hint">{{ $tp('选择要操作的数据集，随后直接进入') }}{{ $tp(workflowActionNames[workflowAction]) }}。</p>
      <div class="filters">
        <el-input v-model="workflowProjectQuery.keyword" clearable :placeholder="$tp('搜索数据集名称或编号')" @keyup.enter="searchWorkflowProjects" @clear="searchWorkflowProjects" />
        <el-button :disabled="busy" @click="searchWorkflowProjects">{{ $tp('搜索数据集') }}</el-button>
      </div>
      <el-table :data="workflowProjects" v-loading="busy" :empty-text="$tp('暂无匹配数据集，请调整搜索或先新建数据集')">
        <el-table-column prop="annotationName" :label="$tp('数据集名称')" min-width="180" />
        <el-table-column prop="projectCode" :label="$tp('数据集编号')" min-width="210" show-overflow-tooltip />
        <el-table-column :label="$tp('操作')" width="100"><template #default="{ row }"><el-button link type="primary" :disabled="busy" @click="selectWorkflowProject(row)">{{ $tp('选择并进入') }}</el-button></template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="workflowProjectQuery.page" :page-size="20" :total="workflowProjectTotal" layout="total, prev, pager, next" @current-change="run(loadWorkflowProjects)" />
      <template #footer><el-button @click="workflowProjectDialog = false">{{ $tp('取消') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="projectDialog" :title="projectForm.id ? $tp('编辑数据集') : $tp('新建数据集')" width="min(960px, 94vw)" :close-on-click-modal="false">
      <el-form label-width="100px" @submit.prevent>
        <el-form-item :label="$tp('数据集名称')" required><el-input v-model="projectForm.annotationName" maxlength="100" /></el-form-item>
        <el-form-item :label="$tp('数据集编号')" required><el-input v-model="projectForm.projectCode" maxlength="64" :placeholder="$tp('字母、数字、下划线或短横线，租户内唯一')" /></el-form-item>
        <el-form-item :label="$tp('标注类型')" required><span v-if="projectForm.id">{{ typeName(projectForm.annotationType) }}</span><el-select v-else v-model="projectForm.annotationType"><el-option-group v-for="group in TASK_GROUPS" :key="group.key" :label="$tp(group.label)"><el-option v-for="item in group.items" :key="item.value" :label="$tp(item.label)" :value="item.value" /></el-option-group></el-select></el-form-item>
        <el-form-item v-if="projectForm.createTime" :label="$tp('创建时间')">{{ projectForm.createTime }}</el-form-item>
        <el-form-item :label="$tp('数据集说明')"><el-input v-model="projectForm.remark" type="textarea" :rows="3" maxlength="1000" show-word-limit /></el-form-item>
        <el-form-item :label="$tp('标注规则')"><el-input v-model="projectForm.annotationRules" type="textarea" :rows="3" maxlength="4000" :placeholder="$tp('说明应标注的对象、边界和排除规则')" /></el-form-item>
      </el-form><template #footer><el-button @click="projectDialog = false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="busy" @click="saveProject">{{ $tp('保存') }}</el-button></template>
    </el-dialog>

    <DatasetImportDialog v-if="project && importDialog" v-model="importDialog" :dataset-id="project.id" :annotation-type="project.annotationType" :initial-source="selectedImportSource" @completed="run(refresh)" @sources="showSources" />

    <VideoFrameDialog v-if="project && frameVideo" v-model="frameDialog" :dataset-id="project.id" :video="frameVideo" @submitted="datasetHistory?.refresh()" />

    <el-dialog v-model="sampleDialog" :title="$tp('样本详情与编辑')" width="960px" destroy-on-close :close-on-click-modal="false">
      <template v-if="activeSample"><div class="sample-detail"><div class="preview">
        <audio v-if="activeSample.mediaType === 'audio' && activeSample.previewUrl" :src="activeSample.previewUrl" controls preload="metadata" style="width:100%" />
        <video v-else-if="activeSample.mediaType === 'video' && activeSample.previewUrl" :src="activeSample.previewUrl" controls preload="metadata" />
        <el-image v-else-if="activeSample.previewUrl" :src="activeSample.previewUrl" fit="contain" :preview-src-list="[activeSample.previewUrl]" preview-teleported />
        <el-empty v-else :description="activeSample.previewError || $tp('文件暂时无法预览')" />
      </div><div class="sample-fields"><el-form label-position="top">
        <el-form-item :label="$tp('样本名称')"><el-input v-model="sampleForm.imageName" maxlength="200" /></el-form-item>
        <el-form-item :label="$tp('来源')"><el-input v-model="sampleForm.sampleSource" maxlength="128" /></el-form-item>
        <el-form-item :label="$tp('样本标签')"><el-select v-model="sampleForm.tags" multiple filterable allow-create default-first-option :reserve-keyword="false"><el-option v-for="label in sampleForm.tags" :key="label" :value="label" /></el-select></el-form-item>
      </el-form><p>{{ activeSample.annotationCount }} {{ $tp('个标注') }}</p>
      <p class="hint">{{ $tp('样本 ID：') }}{{ activeSample.id }}</p>
      <p v-if="activeSample.mediaType === 'audio'">{{ audioMetadata(activeSample) }}</p>
      <template v-if="activeSample.mediaType === 'image' || activeSample.mediaType === 'audio'">
        <p class="hint">{{ $tp('样本质量') }} · {{ $tp(qualityNames[activeSample.qualityStatus] || '待审核') }} {{ activeSample.qualityIssues }} {{ activeSample.qualityNote }}</p>
        <div class="actions"><el-button v-for="(label, action) in qualityNames" :key="action" size="small" :disabled="busy || action === activeSample.qualityStatus" @click="reviewQuality(action)">{{ $tp(label) }}</el-button></div>
        <VideoFrameOrigins v-if="!isAudioProject" :dataset-id="project.id" :sample-id="activeSample.id" />
      </template>
      <el-button v-if="!isAudioProject && activeSample.mediaType === 'video'" type="primary" plain @click="openVideoFrames(activeSample)">{{ $tp('视频切图') }}</el-button>
      </div></div>
      <el-collapse v-if="activeSample.instances?.length"><el-collapse-item :title="$tp('查看标注内容')"><pre>{{ JSON.stringify(activeSample.instances.map(item => ({ labelId: item.labelId, type: item.annotationType, data: item.annotationData })), null, 2) }}</pre></el-collapse-item></el-collapse>
      </template><template #footer><el-button v-if="['image','audio'].includes(activeSample?.mediaType)" @click="annotate(activeSample.id)">{{ $tp('编辑标注') }}</el-button><el-button :loading="busy" type="primary" @click="saveSample">{{ $tp('保存信息') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="splitDialog" :title="$tp('划分训练集和验证集')" width="620px" :close-on-click-modal="false">
      <el-alert type="info" :closable="false" :title="$tp('每条样本只进入一个集合。保存后自动生成版本；已有划分会先自动备份。')" />
      <el-form label-width="105px" class="dialog-form"><el-form-item :label="$tp('划分方式')"><el-select v-model="splitForm.mode"><el-option :label="$tp('按比例随机划分')" value="random" /><el-option :label="$tp('按类别分层划分')" value="stratified" /><el-option :label="$tp('手动指定验证样本')" value="manual" /></el-select></el-form-item>
        <template v-if="splitForm.mode !== 'manual'"><el-form-item :label="$tp('训练集比例')"><el-slider v-model="splitForm.trainPercent" :min="1" :max="99" show-input /><span>{{ $tp('验证集') }} {{ 100 - splitForm.trainPercent }}%</span></el-form-item><el-form-item :label="$tp('随机种子')"><el-input-number v-model="splitForm.seed" :min="0" :max="2147483647" /></el-form-item></template>
        <el-form-item v-else :label="$tp('验证样本 ID')"><el-input v-model="manualIds" type="textarea" :rows="4" :placeholder="$tp('输入样本 ID，逗号或换行分隔；其余满足条件的已标注图片进入训练集')" /><el-button link type="primary" @click="manualIds = selected.map(item => item.id).join('\n')">{{ $tp('使用样本列表中已选的') }} {{ selected.length }} {{ $tp('项') }}</el-button></el-form-item>
        <el-form-item :label="$tp('版本名称')"><el-input v-model="splitForm.versionName" maxlength="100" /></el-form-item>
      </el-form><template #footer><el-button @click="splitDialog = false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="busy" @click="saveSplit">{{ $tp('保存划分') }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="versionDialog" :title="$tp('保存数据集版本')" width="520px"><el-form label-width="85px"><el-form-item :label="$tp('版本名称')"><el-input v-model="versionForm.name" maxlength="100" /></el-form-item><el-form-item :label="$tp('说明')"><el-input v-model="versionForm.description" type="textarea" maxlength="1000" /></el-form-item></el-form><p class="hint">{{ $tp('保留当前样本、标签、标注与训练/验证划分。') }}</p><template #footer><el-button type="primary" :loading="busy" @click="saveVersion">{{ $tp('保存版本') }}</el-button></template></el-dialog>
    <el-dialog v-model="versionDetailDialog" :title="$tp('版本详情')" width="850px"><template v-if="versionDetail"><h3>V{{ versionDetail.version.versionNumber }} · {{ versionDetail.version.versionName }}</h3><p>{{ versionDetail.version.description }}</p><p>{{ $tp('样本') }} {{ versionDetail.version.sampleCount }} {{ $tp('· 训练') }} {{ versionDetail.version.trainCount }} {{ $tp('· 验证') }} {{ versionDetail.version.validationCount }}</p><el-table :data="versionDetail.statistics.distribution"><el-table-column prop="name" :label="$tp('类别')" /><el-table-column prop="total" :label="$tp('样本')" /><el-table-column prop="train" :label="$tp('训练')" /><el-table-column prop="val" :label="$tp('验证')" /></el-table><el-table :data="versionDetail.samples" max-height="350"><el-table-column prop="id" :label="$tp('样本 ID')" min-width="190" /><el-table-column prop="name" :label="$tp('名称')" /><el-table-column :label="$tp('划分')"><template #default="{ row }">{{ $tp(splitNames[row.split]) }}</template></el-table-column></el-table></template></el-dialog>
    <el-dialog v-model="compareDialog" :title="$tp('版本对比')" width="860px"><div class="actions"><span>V{{ compareFrom?.versionNumber }} →</span><el-select v-model="compareTo" @change="run(loadComparison)"><el-option :label="$tp('当前工作数据')" value="current" /><el-option v-for="item in versions.filter(item => item.id !== compareFrom?.id)" :key="item.id" :value="item.id" :label="`V${item.versionNumber} · ${item.versionName}`" /></el-select></div><template v-if="comparison"><p>{{ $tp('新增') }} {{ comparison.added.length }} {{ $tp('· 移除') }} {{ comparison.removed.length }} {{ $tp('· 修改') }} {{ visibleChanges.length }} {{ $tp('· 标注规则') }}{{ comparison.configurationChanged ? $tp('已变化') : $tp('未变化') }} {{ $tp('· 类别配置') }}{{ comparison.labelsChanged ? $tp('已变化') : $tp('未变化') }}</p><el-table :data="comparisonRows" max-height="450" :empty-text="$tp('样本和标注内容一致')"><el-table-column prop="kind" :label="$tp('变化')" width="80" /><el-table-column prop="name" :label="$tp('样本')" /><el-table-column prop="id" label="ID" min-width="180" /><el-table-column :label="$tp('变化内容')"><template #default="{ row }">{{ row.fields?.join('、') || $tp('样本成员变化') }}</template></el-table-column></el-table></template></el-dialog>
  <DatasetGenerationDialog :visible="showGenerationReport" :report="generationReport" @close="showGenerationReport = false" @repair="repairGenerationImage" />
  </div>
</template>

<script setup>
import { TASK_GROUPS, isAudioAnnotationType, getTaskTypeLabel, audioMetadata } from '@/utils/algorithmTaxonomy.mjs'
import FeaturedPublishActions from '@/components/FeaturedPublishActions.vue'
import { translatePhrase as uiText } from '@/i18n'
import DatasetGenerationDialog from './components/DatasetGenerationDialog.vue'
import { viewTrainingDatasetReport } from '@/utils/datasetGeneration'

import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import DataWorkflowGuide from './components/DataWorkflowGuide.vue'
import DatasetSources from './components/DatasetSources.vue'
import DatasetImportDialog from './components/DatasetImportDialog.vue'
import DatasetImportHistory from './components/DatasetImportHistory.vue'
import VideoFrameDialog from './components/VideoFrameDialog.vue'
import VideoFrameOrigins from './components/VideoFrameOrigins.vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as api from '@/api/dataManagement'
import SampleActions from './components/SampleActions.vue'
import SyntheticReview from './components/SyntheticReview.vue'
import IterationAnalysis from './components/IterationAnalysis.vue'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'

const canTraining = computed(() => canAccessPage('/algorithm-training', menuPermissions.value))
const sampleActions = ref(null), reviewKey = ref(0)
const showReviews = () => { reviewKey.value++; tab.value = 'synthetic' }
const returnKinds = { false_positive: '误检', false_negative: '漏检', hard: '难例' }
const qualityNames = { pending: '待审核', accepted: '合格', low: '低质量', excluded: '剔除' }

const route = useRoute(), router = useRouter()
const tool = route.meta.sampleTool
const emptySamplesText = {
  augment: '暂无匹配图片，请调整筛选条件或切换到有标注的数据集。',
  return: '暂无匹配图片，可点击「样本回流」上传新图片。'
}[tool] || '暂无匹配样本，可调整筛选条件或导入图片、视频'
const loading = ref(false), busy = ref(false), project = ref(null), projects = ref([]), projectTotal = ref(0), tab = ref('samples')
const projectQuery = reactive({ keyword: '', page: 1 })
const samples = ref([]), selected = ref([]), sampleTotal = ref(0), stats = ref({}), versions = ref([])
const emptyQuery = () => ({ keyword: '', tag: '', source: '', mediaType: '', returnKind: '', qualityStatus: '', annotationStatus: '', datasetSplit: '', page: 1, size: 20 })
const sampleDefaults = () => ({
  ...emptyQuery(),
  mediaType: tool ? 'image' : '',
  annotationStatus: tool === 'augment' ? 'annotated' : ''
})
const query = reactive(sampleDefaults())
const isAudioProject = computed(() => isAudioAnnotationType(project.value?.annotationType))
const splitNames = { unassigned: '未划分', train: '训练集', val: '验证集' }
const typeName = value => uiText(getTaskTypeLabel(value))
const warn = text => ElMessage.warning(text)
const fileSize = bytes => !bytes ? '0 B' : bytes >= 1048576 ? `${(bytes / 1048576).toFixed(1)} MB` : `${(bytes / 1024).toFixed(1)} KB`
const summaryCards = computed(() => [{ label: '全部样本', value: stats.value.total || 0 }, isAudioProject.value ? { label: '音频样本', value: stats.value.audios || 0 } : { label: '图片 / 视频', value: `${stats.value.images || 0} / ${stats.value.videos || 0}` }, { label: isAudioProject.value ? '可划分音频' : '可划分图片', value: stats.value.eligible || 0 }, { label: '训练 / 验证', value: `${stats.value.splits?.train || 0} / ${stats.value.splits?.val || 0}` }])
const run = async task => { if (busy.value) return; busy.value = true; try { return await task() } catch (error) { if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message || uiText('操作失败，请重试')) } finally { busy.value = false } }
const loadProjects = async () => { loading.value = true; try { const result = await api.listDataProjects(projectQuery); projects.value = result.records; projectTotal.value = result.total } catch (error) { ElMessage.error(error.message) } finally { loading.value = false } }
const loadSamples = async () => { const result = await api.listDataSamples(project.value.id, query); samples.value = result.records; sampleTotal.value = result.total; selected.value = [] }
const refresh = async () => {
  if ((tool && isAudioProject.value) || ['synthetic', 'quality', 'effects'].includes(tool)) return
  const id = project.value.id
  const [summary, history, current] = await Promise.all([api.dataStatistics(id), tool ? [] : api.listDataVersions(id), api.getDataProject(id)])
  stats.value = summary
  versions.value = history
  project.value = current
  await loadSamples()
}
const searchProjects = () => { projectQuery.page = 1; return loadProjects() }
const clearProjectView = () => {
  stats.value = {}
  versions.value = []
  samples.value = []
  sampleTotal.value = 0
  selected.value = []
}
const enter = row => run(async () => {
  clearProjectView()
  project.value = row
  tab.value = 'samples'
  Object.assign(query, sampleDefaults())
  await router.replace({ query: { dataset: row.id } })
  await refresh()
})
const back = async () => {
  clearProjectView()
  project.value = null
  await router.replace({ query: {} })
  await loadProjects()
}
const search = () => run(async () => { query.page = 1; await loadSamples() })
const resetSearch = () => { Object.assign(query, sampleDefaults()); search() }
const annotate = sampleId => project.value && router.push(isAudioProject.value
  ? { path: '/dataset-annotation', query: { dataset: String(project.value.id), image: sampleId == null ? undefined : String(sampleId) } }
  : project.value.annotationType === 'object_detection' ? { path: '/algorithm-standard', query: { annotationId: project.value.id } } : { path: '/dataset-annotation', query: { dataset: project.value.id } })

const workspaceTabs = ref(null)
const workflowProjectDialog = ref(false), workflowAction = ref(''), workflowProjects = ref([]), workflowProjectTotal = ref(0)
const workflowProjectQuery = reactive({ keyword: '', page: 1 })
const workflowActionNames = { import: '导入数据', annotation: '数据标注', versions: '数据集与版本' }
const loadWorkflowProjects = async () => {
  const result = await api.listDataProjects(workflowProjectQuery)
  workflowProjects.value = result.records
  workflowProjectTotal.value = result.total
}
const searchWorkflowProjects = () => run(async () => { workflowProjectQuery.page = 1; await loadWorkflowProjects() })
const executeWorkflow = async action => {
  if (action === 'project') { openProject(project.value || undefined); return }
  if (action === 'import') { openImport(); return }
  if (action === 'annotation') { await annotate(); return }
  if (action === 'versions') {
    tab.value = 'versions'
  }
  await nextTick()
  workspaceTabs.value?.$el?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}
const navigateWorkflow = index => run(async () => {
  const action = ['project', 'import', 'annotation', 'versions'][index]
  if (!action) return
  if (action === 'project' || project.value) { await executeWorkflow(action); return }
  workflowAction.value = action
  workflowProjects.value = []
  workflowProjectTotal.value = 0
  Object.assign(workflowProjectQuery, { keyword: '', page: 1 })
  workflowProjectDialog.value = true
  await loadWorkflowProjects()
})
const selectWorkflowProject = row => run(async () => {
  const action = workflowAction.value
  project.value = await api.getDataProject(row.id)
  Object.assign(query, emptyQuery())
  await refresh()
  await router.replace({ query: { project: row.id } })
  workflowProjectDialog.value = false
  await executeWorkflow(action)
})

const projectDialog = ref(false), projectForm = reactive({})
const openProject = (row = {}) => { Object.keys(projectForm).forEach(key => delete projectForm[key]); Object.assign(projectForm, { annotationName: '', projectCode: `DS-${Date.now()}`, projectType: 'general', annotationType: 'object_detection', remark: '', annotationRules: '' }, row); projectDialog.value = true }
const saveProject = () => run(async () => {
  if (!projectForm.annotationName?.trim() || !/^[A-Za-z0-9_-]{1,64}$/.test(projectForm.projectCode) || !projectForm.projectType?.trim()) return warn('填写名称、类型和有效数据集编号')
  const saved = await api.saveDataProject(projectForm.id, projectForm); projectDialog.value = false; ElMessage.success(uiText('数据集已保存'))
  if (project.value) { project.value = saved; await refresh() } else await loadProjects()
})

const importDialog = ref(false), selectedImportSource = ref(null)
const pageView = ref(!tool && route.query.view === 'sources' ? 'sources' : 'datasets')
const changePageView = () => router.replace({ query: { ...route.query, view: pageView.value === 'sources' ? 'sources' : undefined } })
const showSources = () => { importDialog.value = false; pageView.value = 'sources'; changePageView() }
const openImport = () => { importDialog.value = true }
const useSource = async source => { selectedImportSource.value = source; pageView.value = 'datasets'; await changePageView(); await navigateWorkflow(1) }
const batchAction = () => run(async () => {
  await ElMessageBox.confirm(uiText('删除选中样本及标注？已有版本仍保留，可通过版本回退恢复。'), uiText('批量删除样本'), { type: 'warning', confirmButtonText: uiText('删除'), cancelButtonText: uiText('取消') })
  await api.batchDataSamples(project.value.id, { ids: selected.value.map(item => item.id), action: 'delete', note: '' })
  await refresh()
  ElMessage.success(uiText('样本已删除'))
})
const download = async (versionId, params) => {
  const blob = await api.exportDataSamples(project.value.id, params, versionId)
  if (!(blob instanceof Blob) || blob.type.includes('json')) { const error = blob instanceof Blob ? JSON.parse(await blob.text()) : blob; throw new Error(error.msg || error.message || '导出失败') }
  const url = URL.createObjectURL(blob), link = document.createElement('a'); link.href = url; link.download = `${project.value.projectCode || 'samples'}${versionId ? `-${versionId}` : ''}.zip`; link.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
}
const downloadSamples = () => run(() => download(null, { ...query, ids: selected.value.length ? selected.value.map(item => item.id).join(',') : undefined }))
const downloadVersion = version => run(() => download(version.id))

const sampleDialog = ref(false), activeSample = ref(null), sampleForm = reactive({})
const frameDialog = ref(false), frameVideo = ref(null), datasetHistory = ref(null)
const openVideoFrames = row => { sampleDialog.value = false; frameVideo.value = row; frameDialog.value = true }
const setSample = sample => { activeSample.value = sample; Object.assign(sampleForm, { imageName: sample.imageName, sampleSource: sample.sampleSource || 'upload', tags: [...(sample.tags || [])] }); sampleDialog.value = true }
const showSample = row => run(async () => { setSample(await api.getDataSample(project.value.id, row.id)) })
const reviewQuality = action => run(async () => {
  const row = activeSample.value
  const { value } = await ElMessageBox.prompt(uiText(isAudioProject.value ? '低质量和剔除的音频不参与划分。' : '修改后需重新生成训练包。低质量和剔除的图片不会参加训练。'), uiText('标记为{value0}', { value0: uiText(qualityNames[action]) }), {
    inputValue: row.qualityNote || '', inputPlaceholder: uiText('审核备注（选填）'), inputValidator: text => !text || text.length <= 1000
  })
  await api.batchDataSamples(project.value.id, {
    ids: [row.id], action, note: value || '',
    expected: { imageName: row.imageName, qualityStatus: row.qualityStatus, qualityNote: row.qualityNote || '', datasetSplit: row.datasetSplit || '', datasetPath: project.value.datasetPath || '' }
  })
  Object.assign(activeSample.value, await api.getDataSample(project.value.id, row.id))
  await refresh()
})
const saveSample = () => run(async () => { if (!sampleForm.imageName?.trim() || !sampleForm.sampleSource?.trim()) return warn('名称和来源不能为空'); await api.editDataSample(project.value.id, activeSample.value.id, sampleForm); await refresh(); ElMessage.success(uiText('样本信息已保存')) })

const splitDialog = ref(false), manualIds = ref(''), splitForm = reactive({ mode: 'random', trainPercent: 80, seed: 42, versionName: '数据集划分' })
const openSplit = () => { splitDialog.value = true }
const saveSplit = () => run(async () => { if (!splitForm.versionName.trim()) return warn('填写版本名称'); const ids = manualIds.value.split(/[\s,，]+/).filter(Boolean); if (splitForm.mode === 'manual' && (!ids.length || ids.some(id => !/^\d+$/.test(id)))) return warn('请填写有效的验证样本 ID'); await api.splitDataSamples(project.value.id, { ...splitForm, validationIds: ids }); splitDialog.value = false; await refresh(); ElMessage.success(uiText('已保存划分并生成版本')) })
const versionDialog = ref(false), versionForm = reactive({ name: '', description: '' })
const saveVersion = () => run(async () => { if (!versionForm.name.trim()) return warn('填写版本名称'); await api.saveDataVersion(project.value.id, versionForm); versionDialog.value = false; await refresh(); ElMessage.success(uiText('版本已保存')) })
const showGenerationReport = ref(false), generationReport = ref({})
const reviewingGenerationReport = ref(false)
const reviewGenerationReport = async () => {
  if (!project.value?.id || reviewingGenerationReport.value) return
  reviewingGenerationReport.value = true
  try { const result = await viewTrainingDatasetReport(String(project.value.id)); generationReport.value = result.data; showGenerationReport.value = true }
  catch (error) { ElMessage.error(error.message || uiText('检查清单读取失败')) }
  finally { reviewingGenerationReport.value = false }
}
const repairGenerationImage = imageId => {
  showGenerationReport.value = false
  router.push({ path: project.value.annotationType === 'object_detection' ? '/algorithm-standard' : '/dataset-annotation',
    query: project.value.annotationType === 'object_detection' ? { annotationId: String(project.value.id), image: String(imageId) } : { dataset: String(project.value.id), image: String(imageId) } })
}
const publish = () => run(async () => {
  await ElMessageBox.confirm(uiText('将检查当前样本并生成训练包。有效越界框在训练包中裁剪，原标注保留；相同内容按组划分，原划分先备份。此步骤无需GPU在线。'), uiText('生成训练包'), { confirmButtonText: uiText('生成'), cancelButtonText: uiText('取消') })
  try {
    const result = await api.publishDataTraining(project.value.id)
    if (result.code !== 200 || result.success === false) throw new Error(result.msg || '生成失败')
    if (result.data?.status) { generationReport.value = result.data; showGenerationReport.value = true }
    if (result.data?.status === 'BLOCKED') return
    await refresh()
    ElMessage.success(uiText('训练包已保存，可在算法训练中选择此数据集'))
  } catch (error) {
    const report = error.data?.data || error.response?.data?.data
    if (report?.status === 'BLOCKED') { generationReport.value = report; showGenerationReport.value = true }
    else throw error
  }
})
const restore = row => run(async () => { await ElMessageBox.confirm(uiText('将恢复 V{value0} 的样本、标注和划分。当前状态会先自动保存为新版本，已有训练任务不会修改。', { value0: row.versionNumber }), uiText('回退数据集'), { type: 'warning', confirmButtonText: uiText('备份并回退'), cancelButtonText: uiText('取消') }); await api.restoreDataVersion(project.value.id, row.id); await refresh(); ElMessage.success(uiText('已恢复，并保留回退前的版本')) })
const versionDetailDialog = ref(false), versionDetail = ref(null)
const viewVersion = row => run(async () => { versionDetail.value = await api.getDataVersion(project.value.id, row.id); versionDetailDialog.value = true })
const compareDialog = ref(false), compareFrom = ref(null), compareTo = ref('current'), comparison = ref(null)
const loadComparison = async () => { comparison.value = await api.compareDataVersion(project.value.id, compareFrom.value.id, compareTo.value === 'current' ? undefined : compareTo.value) }
const openCompare = row => run(async () => { compareFrom.value = row; compareTo.value = 'current'; comparison.value = null; await loadComparison(); compareDialog.value = true })
const visibleChanges = computed(() => (comparison.value?.changed || []).map(item => ({ ...item, fields: (item.fields || []).filter(field => field !== '质量') })).filter(item => item.fields.length))
const comparisonRows = computed(() => comparison.value ? [...comparison.value.added.map(item => ({ ...item, kind: uiText('新增') })), ...comparison.value.removed.map(item => ({ ...item, kind: uiText('移除') })), ...visibleChanges.value.map(item => ({ ...item, kind: uiText('修改') }))] : [])

onMounted(async () => {
  const id = route.query.dataset || route.query.project
  if (id && /^\d+$/.test(String(id))) {
    await run(async () => { project.value = await api.getDataProject(id); await refresh() })
  }
  if (!project.value) await loadProjects()
})

watch(() => route.query.dataset || route.query.project, async newId => {
  const nextId = newId ? String(newId) : ''
  const currentId = project.value?.id ? String(project.value.id) : ''
  if (nextId === currentId) return
  clearProjectView()
  if (/^\d+$/.test(nextId)) {
    tab.value = 'samples'
    Object.assign(query, sampleDefaults())
    await run(async () => { project.value = await api.getDataProject(nextId); await refresh() })
  } else {
    project.value = null
    await loadProjects()
  }
})
</script>

<style scoped>
.data-page { padding: 24px; min-height: 100%; background: #fff; color: #303133; overflow: auto; }
.tool-samples > :deep(.el-tabs__header) { display: none; }
.tool-page .tool-heading { border-bottom: 1px solid #ebeef5; padding-bottom: 16px; }
.tool-heading h2 { margin-top: 0; }
.dataset-context { display: flex; align-items: center; gap: 14px; flex-shrink: 0; }
.dataset-context span { max-width: 30vw; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.tool-page .sample-filters { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)) auto auto; }
.tool-page .sample-filters :is(.el-input, .el-select) { width: 100%; }
.tool-page .sample-filters > :nth-child(5) { grid-column: 1; }
@media (max-width: 1100px) {
  .tool-page .sample-filters { display: flex; }
  .tool-page .sample-filters :is(.el-input, .el-select) { width: 165px; }
}
.page-heading, .dataset-intro { display: flex; justify-content: space-between; align-items: center; gap: 20px; margin-bottom: 20px; }
h2 { font-size: 22px; margin: 8px 0; } h3 { font-size: 16px; margin: 20px 0 12px; }
.page-heading p, .dataset-intro p, .hint { color: #7c8594; font-size: 13px; line-height: 1.7; }
.actions, .filters { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.actions .el-button + .el-button { margin-left: 0; }
.filters { margin-bottom: 18px; } .filters .el-input { width: 230px; } .sample-filters .el-input { width: 200px; } .filters .el-select { width: 135px; }
.stat-grid { display: grid; grid-template-columns: repeat(4, minmax(120px, 1fr)); gap: 14px; margin-bottom: 20px; }
.stat-card { padding: 17px 20px; border: 1px solid #e8ecf2; background: #f9fafc; border-radius: 8px; }
.stat-card span { display: block; color: #7c8594; font-size: 13px; } .stat-card strong { display: block; margin-top: 10px; font-size: 25px; font-weight: 600; }
.sample-toolbar { padding: 2px 0 16px; } .sample-toolbar > span { color: #606266; font-size: 13px; }
.sample-toolbar :deep(.action-trigger .el-button) { height: 32px; font-size: 14px; padding: 8px 12px; }
.sample-filters .el-button + .el-button { margin-left: 0; }
.sample-name { display: flex; align-items: center; gap: 12px; } .sample-name .el-image, .media-icon { width: 48px; height: 44px; flex-shrink: 0; border-radius: 5px; }
.media-icon { display: inline-flex; align-items: center; justify-content: center; background: #edf2fa; color: #667da2; font-size: 12px; }
small { display: block; color: #909399; margin-top: 4px; } .issue { overflow: hidden; max-width: 190px; text-overflow: ellipsis; white-space: nowrap; }
.tag { margin: 2px 4px 2px 0; } .el-pagination { margin-top: 20px; justify-content: flex-end; }
.source-input { margin-bottom: 15px; } .error-text { color: #d9534f; }
.sample-detail { display: grid; grid-template-columns: 1.2fr 1fr; gap: 24px; } .preview { min-height: 320px; background: #f3f5f8; display: flex; align-items: center; justify-content: center; border-radius: 8px; }
.preview .el-image, .preview video { width: 100%; max-height: 440px; } .sample-fields .el-select { width: 100%; } .review-actions { margin-top: 14px; }
.dialog-form { margin-top: 24px; } pre { white-space: pre-wrap; max-height: 200px; overflow: auto; font-size: 12px; }
@media (max-width: 1000px) { .stat-grid { grid-template-columns: repeat(3, 1fr); } .page-heading, .dataset-intro { align-items: flex-start; flex-direction: column; } }
</style>
