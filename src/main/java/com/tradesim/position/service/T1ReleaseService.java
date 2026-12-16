package com.tradesim.position.service;

import com.tradesim.position.entity.PositionT1Release;
import com.tradesim.position.mapper.PositionT1ReleaseMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;

@Slf4j
@Service
@RequiredArgsConstructor
public class T1ReleaseService {
    private final PositionT1ReleaseMapper releases;
    private final T1ReleaseWorker worker;

    private PositionT1Release cursor;
    private LocalDate cutoff;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public synchronized void releaseDue(LocalDate today) {
        if (cursor == null) {
            cutoff = today;
            cursor = new PositionT1Release();
            cursor.setReleaseDate(LocalDate.of(1000,1,1));
            cursor.setAccountId(0L);
            cursor.setSecurityId(0L);
            cursor.setId(0L);
        }
        int errors = 0;
        for (int i=0; i<10; i++) {
            var page = releases.findDue(cutoff, cursor);
            for (var row : page) {
                cursor = row;
                try {
                    worker.release(row.getId(), cutoff);
                } catch (RuntimeException ex) {
                    if (++errors <= 5) log.warn("解禁回滚 release={} type={}",row.getId(),ex.getClass().getSimpleName());
                }
            }
            if (page.size()<100) {
                cursor = null;
                break;
            }
        }
        if (errors>0) log.warn("解禁待重试 errors={} resume={}",errors,cursor!=null);
    }
}
