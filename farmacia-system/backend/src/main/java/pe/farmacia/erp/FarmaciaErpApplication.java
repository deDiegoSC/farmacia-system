package pe.farmacia.erp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FarmaciaErpApplication {
    public static void main(String[] args) {
        SpringApplication.run(FarmaciaErpApplication.class, args);
    }
}
