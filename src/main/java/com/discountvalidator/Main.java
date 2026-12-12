package com.discountvalidator;

import com.discountvalidator.db.Database;
import com.discountvalidator.http.ApiServer;
import com.discountvalidator.service.CouponService;

public final class Main {
    public static void main(String[] args) throws Exception {
        Database db = Database.fromConfig();
        System.out.println("Initialising database schema and sample data...");
        db.initialize();
        new ApiServer(new CouponService(db), db.serverPort()).start();
        System.out.println("Discount Rule Validator running on http://localhost:" + db.serverPort());
        System.out.println("Try: GET http://localhost:" + db.serverPort() + "/api/coupons");
    }
}
