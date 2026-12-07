package com.whattocook.recommendation.event;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** 취향 신호 반영 전용 스레드 풀. LLM 풀(aiRecipeExecutor)과 섞이지 않게 이름으로 지정해 쓴다. */
@EnableAsync
@Configuration
public class TasteSignalExecutorConfig {

    public static final String EXECUTOR = "tasteSignalExecutor";

    @Bean(EXECUTOR)
    public ThreadPoolTaskExecutor tasteSignalExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("taste-signal-");
        // 넘치면 버린다: 취향 신호 몇 건보다 커밋이 끝난 사용자 요청이 에러로 바뀌지 않는 게 중요하다.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
        return executor;
    }
}
