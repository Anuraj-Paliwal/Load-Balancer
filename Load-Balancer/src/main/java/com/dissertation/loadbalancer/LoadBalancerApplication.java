package com.dissertation.loadbalancer;

import org.springframework.boot.SpringApplication; ///Launching the webserver
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class LoadBalancerApplication {

	public static void main(String[] args) {
		SpringApplication.run(LoadBalancerApplication.class, args);
		System.out.println("Load Balancer Initialized!");
		System.out.println("Dashboard: http://localhost:9090");
		System.out.println("API: http://localhost:9090/api");
	}

	/*Bean
	public CommandLineRunner init(List<DatabaseServer> servers) {
		return args -> {
			System.out.println("✓ Connected to " + servers.size() + " database servers");
		};*/
}

//apache commons math, netty, JHM/VisualVM (CPU and thread management),Siege/JMeter (StressTesting), JFreeChart
