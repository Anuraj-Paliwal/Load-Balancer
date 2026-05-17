package com.dissertation.loadbalancer.controller;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Random;
import java.util.concurrent.Executors;

@RestController
@CrossOrigin(origins = "*")
public class Strem_Controller {

    /**
     * SSE endpoint:
     * GET /stream?workers=...&requests=...
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestParam int workers,
            @RequestParam int requests
    ) {

        SseEmitter emitter = new SseEmitter(0L);
        Random random = new Random();

        Executors.newSingleThreadExecutor().submit(() -> {
            try {
                int total = workers * requests;

                for (int i = 0; i < total; i++) {

                    // Simulated backend response
                    String server = "server-" + (1 + random.nextInt(3));
                    int status = random.nextDouble() < 0.85 ? 200 : 500;

                    emitter.send(server + "," + status);

                    Thread.sleep(5); // simulate load
                }

                emitter.complete();

            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }
}