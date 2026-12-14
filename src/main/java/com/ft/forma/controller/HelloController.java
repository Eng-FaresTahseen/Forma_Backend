package com.ft.forma.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

    @GetMapping(value = "/" , produces = "text/html")
    public String index(){
        return "<h1 style='color:green; text-align: center;'>Don't worry , I am working</h1>";
    }

}
