package com.whattocook.price.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 하루 2회(기본 06:00, 18:00 KST) 네이버 쇼핑 가격을 수집한다. 여러 인스턴스 중 락을 잡은 하나만 실행한다.
 * lockAtLeastFor는 인스턴스 간 시계 차이로 늦게 깨어난 인스턴스가 끝난 작업을 다시 돌리지 않게 한다.
 */
@Component
@RequiredArgsConstructor
public class NaverPriceCollectJob {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final NaverPriceCollectService collectService;

    @Scheduled(cron = "${app.price.naver.cron}", zone = "Asia/Seoul")
    @SchedulerLock(name = "naverPriceCollect", lockAtMostFor = "PT1H", lockAtLeastFor = "PT5M")
    public void run() {
        // 기준 시각은 시드(MANUAL)와 같이 KST 벽시계 시각으로 저장한다.
        collectService.collect(LocalDateTime.now(KST).truncatedTo(ChronoUnit.MINUTES));
    }
}
