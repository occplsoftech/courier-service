package com.courier.modules.company.api;

import com.courier.modules.company.application.UserImportService;
import com.courier.modules.company.application.UserImportService.Report;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** Users → Import Users: the user list (Username, Name, Email, Contact No, UserType, Branch Code), company admins. */
@RestController
@RequestMapping("/api/v1/users/import")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Users", description = "Company users")
public class UserImportController {

    private final UserImportService service;

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check a user list row by row (saves nothing)")
    public ApiResponse<Report> preview(@RequestParam("file") MultipartFile file) throws IOException {
        return ApiResponse.success(service.preview(file.getInputStream()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Create the users in the list",
            description = "One per row at their branch; default password Pass@12345, to be replaced at the first sign-in. "
                    + "Rows with errors and usernames that already exist are skipped.")
    public ApiResponse<Report> apply(@RequestParam("file") MultipartFile file) throws IOException {
        Report r = service.apply(file.getInputStream());
        return ApiResponse.success(r, "%d user(s) created".formatted(r.create()));
    }
}
