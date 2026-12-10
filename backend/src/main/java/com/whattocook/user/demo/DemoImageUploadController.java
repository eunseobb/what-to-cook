package com.whattocook.user.demo;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
@RequiredArgsConstructor
public class DemoImageUploadController {

    private final DemoImageUploadService uploads;

    @PutMapping("/api/uploads/demo/{ticket}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upload(@PathVariable UUID ticket, HttpServletRequest request) {
        uploads.upload(ticket, request);
    }
}
