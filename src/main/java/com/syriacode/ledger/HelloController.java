package com.syriacode.ledger;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A first endpoint, to see how Spring Boot works. Step 1 deletes it. */
@RestController
public class HelloController {

    record Greeting(String message, int length) {
    }

    @GetMapping("/hello/{name}")
    Greeting hello(@PathVariable String name) {
        return new Greeting("Hello, " + name + "!", name.length());
    }
}
