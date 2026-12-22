package com.javastorm.shop.web;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

/** 政策页和联系页：/pages/shipping、returns、privacy、terms、contact。正文在 templates/store/policy.html。 */
@Controller
public class PolicyController {

    static final Set<String> PAGES = Set.of("shipping", "returns", "privacy", "terms", "contact");

    @GetMapping("/pages/{page}")
    public String page(@PathVariable String page, Model model) {
        if (!PAGES.contains(page)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        model.addAttribute("page", page);
        return "store/policy";
    }
}
