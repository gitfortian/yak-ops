package io.yak.ops.dao.repository.impl.multimodal;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.mapper.MultimodalSourceMapper;
import io.yak.ops.dao.repository.BaseDao;
import io.yak.ops.dao.repository.multimodal.MultimodalSourceDao;

import java.util.List;

import org.springframework.stereotype.Repository;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import lombok.NonNull;

@Repository
public class MultimodalSourceDaoImpl extends BaseDao<MultimodalSourcePO, MultimodalSourceMapper>
        implements
            MultimodalSourceDao {

    public MultimodalSourceDaoImpl(@NonNull MultimodalSourceMapper mapper) {
        super(mapper);
    }

    @Override
    public MultimodalSourcePO queryByIdAndProject(long id, long projectCode) {
        return mybatisMapper.selectOne(new QueryWrapper<MultimodalSourcePO>()
                .eq("id", id).eq("project_code", projectCode));
    }

    @Override
    public List<MultimodalSourcePO> listByProject(long projectCode) {
        return mybatisMapper.selectList(new QueryWrapper<MultimodalSourcePO>()
                .eq("project_code", projectCode).orderByDesc("id"));
    }

    @Override
    public boolean existsName(long projectCode, String name, Long excludeId) {
        QueryWrapper<MultimodalSourcePO> wrapper = new QueryWrapper<MultimodalSourcePO>()
                .eq("project_code", projectCode).eq("name", name);
        if (excludeId != null) {
            wrapper.ne("id", excludeId);
        }
        return mybatisMapper.selectCount(wrapper) > 0;
    }
}
