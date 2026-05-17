package com.dissertation.loadbalancer.controller;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class Controller_For_Curl {

    private Process currentProcess;

    /**
     * START LOAD TEST
     * POST /api/run-curl?workers=10&requests=20
     */
    @PostMapping("/run-curl")
    public ResponseEntity<?> runCurl(
            @RequestParam int workers,
            @RequestParam int requests
    ) {
        try {

            String scriptPath = "/mnt/c/Users/anura/Documents/GitHub/GameTheory-LoadBalancer/Load-Balancer/curling.sh";

            System.out.println("Running script: " + scriptPath);

            ProcessBuilder pb = new ProcessBuilder(
                    "wsl",
                    "bash",
                    scriptPath,
                    String.valueOf(workers),
                    String.valueOf(requests)
            );

            pb.redirectErrorStream(true);

            currentProcess = pb.start();

            // 🔥 Read output from curling.sh
            new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(currentProcess.getInputStream()))) {

                    String line;
                    while ((line = br.readLine()) != null) {
                        System.out.println("[curling.sh] " + line);

                        // Later you can forward this to SSE
                    }

                } catch (Exception e) {
                    e.printStackTrace();
                }
            }).start();

            return ResponseEntity.ok("curling.sh started");

        } catch (Exception e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError()
                    .body("Failed to start script: " + e.getMessage());
        }
    }

    /**
     * STOP SCRIPT
     * POST /api/stop-curl
     */
    @PostMapping("/stop-curl")
    public ResponseEntity<?> stopCurl() {
        if (currentProcess != null) {
            currentProcess.destroy();
        }
        return ResponseEntity.ok("stopped");
    }
}