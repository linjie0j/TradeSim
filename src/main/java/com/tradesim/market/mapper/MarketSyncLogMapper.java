package com.tradesim.market.mapper;

import com.tradesim.market.entity.MarketSyncLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface MarketSyncLogMapper {

    @Insert("""
        INSERT INTO market_sync_log (task_type, data_source, trigger_type, target_start_date, target_end_date)
        VALUES (#{taskType}, #{dataSource}, #{triggerType}, #{targetStartDate,jdbcType=DATE},
                #{targetEndDate,jdbcType=DATE})
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertRunning(MarketSyncLog log);

    @Select("SELECT * FROM market_sync_log WHERE id = #{id}")
    MarketSyncLog findById(@Param("id") long id);

    @Update("""
        UPDATE market_sync_log
        SET source_record_count = #{sourceRecordCount},
            imported_count = #{importedCount},
            rejected_count = #{rejectedCount},
            filtered_count = #{filteredCount},
            process_exit_code = #{processExitCode,jdbcType=INTEGER},
            error_summary = #{errorSummary,jdbcType=VARCHAR}
        WHERE id = #{id} AND status = 'RUNNING'
        """)
    int updateResult(MarketSyncLog log);

    @Update("""
        UPDATE market_sync_log
        SET status = #{status,jdbcType=VARCHAR}, finished_at = #{finishedAt,jdbcType=TIMESTAMP}
        WHERE id = #{id} AND status = 'RUNNING'
          AND CAST(#{status,jdbcType=VARCHAR} AS BINARY) IN ('SUCCESS', 'PARTIAL', 'FAILED')
          AND #{finishedAt,jdbcType=TIMESTAMP} IS NOT NULL
        """)
    int finish(@Param("id") long id,
               @Param("status") String status,
               @Param("finishedAt") LocalDateTime finishedAt);
}
