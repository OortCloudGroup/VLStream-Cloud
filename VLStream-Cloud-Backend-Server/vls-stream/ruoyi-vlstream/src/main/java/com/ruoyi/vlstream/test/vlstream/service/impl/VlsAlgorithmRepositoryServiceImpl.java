/*
 * SPDX-FileCopyrightText: 2021 RuoYi-Flowable-Plus
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: RuoYi-Flowable-Plus
 * Updated by: ChaoQun Lei
 */

package com.ruoyi.vlstream.test.vlstream.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.ruoyi.vlstream.test.common.enums.YesNoEnum;
import org.springblade.core.mp.base.BaseServiceImpl;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmRepositoryTypeEnum;
import com.ruoyi.vlstream.test.vlstream.excel.VlsAlgorithmRepositoryExcel;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmMapper;
import com.ruoyi.vlstream.test.vlstream.mapper.VlsAlgorithmRepositoryMapper;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmRepository;
import com.ruoyi.vlstream.test.vlstream.pojo.vo.AlgorithmRepositoryVO;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAlgorithmRepositoryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

/**
 * algorithm service
 *
 * @author Oort
 * @since 2025-12-23
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VlsAlgorithmRepositoryServiceImpl extends BaseServiceImpl<VlsAlgorithmRepositoryMapper, AlgorithmRepository> implements IVlsAlgorithmRepositoryService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.ruoyi.vlstream.test.vlstream.service.SharedAlgorithmCatalog shared;

	private final VlsAlgorithmRepositoryMapper algorithmRepositoryMapper;
	private final VlsAlgorithmMapper algorithmMapper;

	@Override
	public IPage<AlgorithmRepositoryVO> selectVlsAlgorithmRepositoryPage(IPage<AlgorithmRepositoryVO> page, AlgorithmRepositoryVO vlsAlgorithmRepository) {
		return page.setRecords(baseMapper.selectVlsAlgorithmRepositoryPage(page, vlsAlgorithmRepository));
	}

	@Override
	public List<VlsAlgorithmRepositoryExcel> exportVlsAlgorithmRepository(Wrapper<AlgorithmRepository> queryWrapper) {
		List<VlsAlgorithmRepositoryExcel> vlsAlgorithmRepositoryList = baseMapper.exportVlsAlgorithmRepository(queryWrapper);
		//vlsAlgorithmRepositoryList.forEach(vlsAlgorithmRepository -> {
		//	vlsAlgorithmRepository.setTypeName(DictCache.getValue(DictEnum.YES_NO, VlsAlgorithmRepositoryEntity.getType()));
		//});
		return vlsAlgorithmRepositoryList;
	}

	@Override
	public IPage<AlgorithmRepository> selectRepositoryPage(Page<AlgorithmRepository> page,
														   String name,
														   String repositoryType,
														   String status) {
		log.info("分页查询算法仓库列表，参数：name={}, repositoryType={}, status={}", name, repositoryType, status);
		return algorithmRepositoryMapper.selectRepositoryPage(page, name, repositoryType, status);
	}

	@Override
	public List<AlgorithmRepository> getEnabledRepositories() {
		log.info("查询所有启用的算法仓库");
		return algorithmRepositoryMapper.selectEnabledRepositories();
	}

	@Override
	public List<AlgorithmRepository> getByRepositoryType(String repositoryType) {
		log.info("根据类型查询算法仓库：{}", repositoryType);
		return algorithmRepositoryMapper.selectByRepositoryType(repositoryType);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean createRepository(AlgorithmRepository repository) {
		log.info("创建算法仓库：{}", repository.getName());
        validateParent(repository.getParentId());
        if (shared != null && shared.available()) {
            repository.setTenantId(com.ruoyi.common.helper.TenantContextHolder.getTenantId());
        }

		// whether
		QueryWrapper<AlgorithmRepository> queryWrapper = new QueryWrapper<>();
		queryWrapper.eq("name", repository.getName());
		if (count(queryWrapper) > 0) {
			log.warn("算法仓库名称已存在：{}", repository.getName());
			return false;
		}

		// Set value
		if (repository.getAlgorithmCount() == null) {
			repository.setAlgorithmCount(0);
		}
		if (repository.getRepositoryType() == null) {
			repository.setRepositoryType(AlgorithmRepositoryTypeEnum.extended);
		}
		if (repository.getStatus() == null) {
			repository.setStatus(YesNoEnum.YES.getCode());
		}

		return save(repository);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean updateRepository(AlgorithmRepository repository) {
		log.info("更新算法仓库：ID={}, Name={}", repository.getId(), repository.getName());

		// whether to algorithm ( Update field)
		AlgorithmRepository existing = getById(repository.getId());
        if (existing == null) return false;
        if (shared != null) shared.checkCatalogWritable(existing);
        if (repository.getParentId() != null && !java.util.Objects.equals(repository.getParentId(), existing.getParentId())) {
            validateParent(repository.getParentId());
        }
        repository.setTenantId(existing.getTenantId());
		if (existing.getRepositoryType() == AlgorithmRepositoryTypeEnum.basic) {
			// algorithm only Update remark and
			repository.setName(existing.getName());
			repository.setRepositoryType(existing.getRepositoryType());
		}

		return updateById(repository);
	}

    private void validateParent(Long parentId) {
        if (shared == null || !shared.available() || parentId == null || parentId == 0L) return;
        AlgorithmRepository parent = getById(parentId);
        if (parent == null) throw new com.ruoyi.common.exception.ServiceException("上级分类不存在或无权操作");
        shared.checkCatalogWritable(parent);
    }

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean deleteRepository(Long id) {
		log.info("删除算法仓库：ID={}", id);

		// whether to algorithm ( Delete )
		AlgorithmRepository repository = getById(id);
        if (repository == null) return false;
        if (shared != null) shared.checkCatalogWritable(repository);
		if (repository != null && "basic".equals(repository.getRepositoryType())) {
			log.warn("不允许删除基础预置算法库：ID={}", id);
			return false;
		}

		return removeById(id);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean batchDeleteRepositories(List<Long> ids) {
		log.info("批量删除算法仓库：IDs={}", ids);

		// algorithm
		List<AlgorithmRepository> repositories = listByIds(ids);
        if (shared != null) repositories.forEach(shared::checkCatalogWritable);
		List<Long> allowedIds = repositories.stream()
			.filter(repo -> !"basic".equals(repo.getRepositoryType()))
			.map(AlgorithmRepository::getId)
			.collect(Collectors.toList());

		if (allowedIds.isEmpty()) {
			log.warn("没有可删除的算法仓库");
			return false;
		}

		return removeByIds(allowedIds);
	}

	@Override
	public boolean updateRepositoryStatus(Long id, String status) {
		log.info("更新算法仓库状态：ID={}, Status={}", id, status);

		UpdateWrapper<AlgorithmRepository> updateWrapper = new UpdateWrapper<>();
        if (shared != null && shared.available()) updateWrapper.isNull("shared_catalog_id");
        else updateWrapper.and(query -> query.isNull("shared_catalog_id").or().ne("name", "智能语音"));
        updateWrapper.eq("id", id).set("status", status);

		return update(new AlgorithmRepository(), updateWrapper);
	}

	@Override
	public boolean batchUpdateRepositoryStatus(List<Long> ids, String status) {
		log.info("批量更新算法仓库状态：IDs={}, Status={}", ids, status);

		UpdateWrapper<AlgorithmRepository> updateWrapper = new UpdateWrapper<>();
        if (shared != null && shared.available()) {
            List<AlgorithmRepository> owned = listByIds(ids);
            if (owned.size() != new java.util.HashSet<>(ids).size()) {
                throw new com.ruoyi.common.exception.ServiceException("部分算法库不存在或无权操作");
            }
            owned.forEach(shared::checkCatalogWritable);
            updateWrapper.isNull("shared_catalog_id");
        } else {
            updateWrapper.and(query -> query.isNull("shared_catalog_id").or().ne("name", "智能语音"));
        }
        updateWrapper.in("id", ids)
			.set("status", status);

		return update(new AlgorithmRepository(), updateWrapper);
	}

	@Override
	public Long countRepositories() {
		log.info("统计算法仓库数量");
		return algorithmRepositoryMapper.countRepositories();
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public void updateAlgorithmCount(Long repositoryId) {
		log.info("更新算法仓库的算法数量：ID={}", repositoryId);

		Long count = algorithmMapper.countByRepositoryId(repositoryId);

		UpdateWrapper<AlgorithmRepository> updateWrapper = new UpdateWrapper<>();
        if (shared != null && shared.available()) updateWrapper.isNull("shared_catalog_id");
		updateWrapper.eq("id", repositoryId)
			.set("algorithm_count", count);

		update(new AlgorithmRepository(), updateWrapper);
	}

}
