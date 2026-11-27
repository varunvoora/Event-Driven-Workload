package com.eventdriven.workload.producer.repository;

import com.eventdriven.workload.producer.config.ProducerProperties;
import com.eventdriven.workload.producer.exception.RedisUnavailableException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class RedisJobQueueRepository implements JobQueueRepository {

    private final StringRedisTemplate redisTemplate;
    private final ProducerProperties properties;

    public RedisJobQueueRepository(StringRedisTemplate redisTemplate, ProducerProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    @Override
    public long enqueue(String serializedJob) {
        try {
            Long depth = redisTemplate.opsForList().rightPush(properties.getQueueKey(), serializedJob);
            return depth != null ? depth : getQueueDepth();
        } catch (DataAccessException ex) {
            throw new RedisUnavailableException("Redis unavailable while enqueueing job", ex);
        }
    }

    @Override
    public long enqueueBatch(List<String> serializedJobs) {
        try {
            Long depth = redisTemplate.opsForList().rightPushAll(properties.getQueueKey(), serializedJobs);
            return depth != null ? depth : getQueueDepth();
        } catch (DataAccessException ex) {
            throw new RedisUnavailableException("Redis unavailable while enqueueing batch jobs", ex);
        }
    }

    @Override
    public long getQueueDepth() {
        try {
            Long size = redisTemplate.opsForList().size(properties.getQueueKey());
            return size != null ? size : 0L;
        } catch (DataAccessException ex) {
            throw new RedisUnavailableException("Redis unavailable while reading queue depth", ex);
        }
    }

    @Override
    public boolean isHealthy() {
        try {
            String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
            return "PONG".equalsIgnoreCase(pong);
        } catch (Exception ex) {
            return false;
        }
    }
}
