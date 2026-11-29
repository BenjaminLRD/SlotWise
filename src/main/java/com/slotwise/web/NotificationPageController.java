package com.slotwise.web;

import java.util.UUID;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.slotwise.common.exception.ApplicationException;
import com.slotwise.notification.NotificationService;

/** The notification inbox page. Everything is scoped to the signed-in user inside {@link NotificationService}. */
@Controller
class NotificationPageController {

    private static final int PAGE_SIZE = 20;

    private final NotificationService notifications;

    NotificationPageController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/notifications")
    String inbox(@RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("result", notifications.listMine(page, PAGE_SIZE));
        return "notifications";
    }

    @PostMapping("/notifications/{id}/read")
    String read(@PathVariable UUID id, RedirectAttributes redirect) {
        try {
            notifications.markRead(id);
        } catch (ApplicationException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/notifications";
    }

    @PostMapping("/notifications/read-all")
    String readAll() {
        notifications.markAllRead();
        return "redirect:/notifications";
    }
}
