package com.ft.forma.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

    @GetMapping(value = "/" , produces = "text/html")
    public String index(){
        return "<b>Don't worry , I am working</b>";
    }

}
