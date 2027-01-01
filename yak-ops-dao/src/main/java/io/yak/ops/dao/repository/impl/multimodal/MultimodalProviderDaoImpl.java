package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.mapper.MultimodalProviderMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.multimodal.MultimodalProviderDao;

import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import lombok.NonNull;

@Repository
public class MultimodalProviderDaoImpl extends BaseDao<MultimodalProviderPO, MultimodalProviderMapper>
        implements
            MultimodalProviderDao {

    public MultimodalProviderDaoImpl(@NonNull MultimodalProviderMapper mapper) {
        super(mapper);
    }

    @Override
    public MultimodalProviderPO queryByIdAndProject(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalProviderPO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public List<MultimodalProviderPO> listByProject(long projectCode) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalProviderPO>()
                .eq("project_code", projectCode).orderByDesc("id"));
    }

    @Override
    public boolean existsName(long projectCode, String name, Long excludeId) {
        QueryWrapper<MultimodalProviderPO> wrapper = new QueryWrapper<MultimodalProviderPO>()
                .eq("project_code", projectCode).eq("name", name);
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        return mybatisMapper.selectCount(wrapper) > 0;
    }
}
