package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.mapper.MultimodalDatasetMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;

import org.apache.commons.lang3.StringUtils;

import java.util.Date;
import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import lombok.NonNull;

@Repository
public class MultimodalDatasetDaoImpl extends BaseDao<MultimodalDatasetPO, MultimodalDatasetMapper>
        implements
            MultimodalDatasetDao {

    public MultimodalDatasetDaoImpl(@NonNull MultimodalDatasetMapper mapper) {
        super(mapper);
    }

    @Override
    public MultimodalDatasetPO queryByIdAndProject(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalDatasetPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public MultimodalDatasetPO queryByIdAndProjectForUpdate(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalDatasetPO>()
                .eq("id", id).eq("project_code", projectCode).last("FOR UPDATE"));
    }

    @Override
    public int updateIndexTable(long id, long projectCode, int generation, String table, Date now) {
        return mybatisMapper.update(null, new UpdateWrapper<MultimodalDatasetPO>()
                .eq("id", id).eq("project_code", projectCode)
                .set("index_generation", generation)
                .set("index_table", table)
                .set("update_time", now));
    }

    @Override
    public IPage<MultimodalDatasetPO> queryPageByProject(Page<MultimodalDatasetPO> page, long projectCode,
                                                         String keyword, String viewer, boolean includePrivate) {
        QueryWrapper<MultimodalDatasetPO> wrapper = new QueryWrapper<MultimodalDatasetPO>()
                .eq("project_code", projectCode).ne("status", "DELETING");
        if (StringUtils.isNotBlank(keyword)) {
            wrapper.and(w -> w.like("name", keyword)
                    .or().like("description", keyword)
                    .or().like("owner", keyword));
        }
        if (!includePrivate) {
            wrapper.and(w -> w.eq("visibility", "PROJECT")
                    .or(x -> x.eq("visibility", "PRIVATE").eq("owner", viewer == null ? "" : viewer)));
        }
        return mybatisMapper.selectPage(page, wrapper.orderByDesc("id"));
    }

    @Override
    public List<MultimodalDatasetPO> listByProject(long projectCode) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalDatasetPO>()
                .eq("project_code", projectCode).orderByDesc("id"));
    }

    @Override
    public boolean existsName(long projectCode, String name, Long excludeId) {
        QueryWrapper<MultimodalDatasetPO> wrapper = new QueryWrapper<MultimodalDatasetPO>()
                .eq("project_code", projectCode).eq("name", name);
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        return mybatisMapper.selectCount(wrapper) > 0;
    }
}
