package com.slotwise.web;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import jakarta.servlet.http.HttpServletRequest;

import com.slotwise.identity.AccountUserDetails;
import com.slotwise.notification.NotificationService;

/** Makes the signed-in user's display name and unread-notification count available to every template (navigation bar). */
@ControllerAdvice(basePackages = "com.slotwise.web")
class WebModelAdvice {

    /** Optional so that controller-only test slices, which have no notification module, still load. */
    private final ObjectProvider<NotificationService> notifications;

    /** Campus photographs that actually exist, so pages only ask the browser for files that are there. */
    private final Set<String> campusPhotos = Stream.of("dusk", "facade", "courtyard", "aerial")
            .filter(name -> new ClassPathResource("static/images/campus/campus-" + name + ".webp").exists())
            .collect(Collectors.toUnmodifiableSet());

    WebModelAdvice(ObjectProvider<NotificationService> notifications) {
        this.notifications = notifications;
    }

    /** Names of the available photographs (decoration only; pages fall back to a gradient without them). */
    @ModelAttribute("campusPhotos")
    Set<String> campusPhotos() {
        return campusPhotos;
    }

    /** The request path, so the navigation can highlight the current section. */
    @ModelAttribute("currentPath")
    String currentPath(HttpServletRequest request) {
        return request.getRequestURI();
    }

    @ModelAttribute("currentUser")
    String currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof AccountUserDetails principal
                ? principal.fullName()
                : null;
    }

    /** Zero for anonymous visitors; one small indexed count query for signed-in users. */
    @ModelAttribute("unreadNotifications")
    long unreadNotifications() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        NotificationService service = notifications.getIfAvailable();
        return service != null && authentication != null && authentication.getPrincipal() instanceof AccountUserDetails
                ? service.unreadCount()
                : 0L;
    }
}
