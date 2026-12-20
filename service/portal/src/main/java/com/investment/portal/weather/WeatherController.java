package com.investment.portal.weather;

import kwak.common.util.ResponseUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/weather")
@RequiredArgsConstructor
class WeatherController {
    private final WeatherService service;
    record Stop(String reason) {}

    private boolean admin(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    @GetMapping
    ResponseEntity<?> board(Authentication auth, @RequestParam LocalDate day,
                            @RequestParam(defaultValue = "false") boolean week) {
        return ResponseUtil.success(WeatherBoard.build(service.entries(), auth.getName(), admin(auth), day, week));
    }

    @PostMapping
    ResponseEntity<?> register(Authentication auth, @RequestBody WeatherService.Draft draft) {
        service.register(auth.getName(), admin(auth), draft);
        return ResponseUtil.created(true, "예측을 등록했습니다.");
    }

    @PostMapping("/{id}/stop")
    ResponseEntity<?> stop(Authentication auth, @PathVariable long id, @RequestBody Stop stop) {
        service.stop(id, auth.getName(), admin(auth), stop.reason());
        return ResponseUtil.success(true);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<?> delete(Authentication auth, @PathVariable long id) {
        service.delete(id, admin(auth));
        return ResponseUtil.success(true);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> error(ResponseStatusException e) {
        return ResponseUtil.error(HttpStatus.valueOf(e.getStatusCode().value()), e.getReason());
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> invalid() {
        return ResponseUtil.badRequest("날짜와 입력 형식을 확인하세요.");
    }
}
