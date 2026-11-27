package com.typedash.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {

    /**
     * Invite links look like /room/abc123 and are handled by the single-page client.
     */
    @GetMapping("/room/{id}")
    public String room() {
        return "forward:/index.html";
    }
}
