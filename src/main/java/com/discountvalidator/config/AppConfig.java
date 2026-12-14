package com.discountvalidator.config;

import com.discountvalidator.db.Database;
import com.discountvalidator.service.CouponService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    @Bean
    public Database database() throws Exception {
        Database db = Database.fromConfig();
        System.out.println("Initialising database schema and sample data...");
        db.initialize();
        return db;
    }

    @Bean
    public CouponService couponService(Database db) {
        return new CouponService(db);
    }
}
