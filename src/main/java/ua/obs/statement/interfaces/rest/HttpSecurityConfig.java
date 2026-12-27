package ua.obs.statement.interfaces.rest;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import ua.obs.statement.domain.StatementProblem;
import ua.obs.statement.domain.account.AccountAccess;
import ua.obs.statement.domain.account.CustomerActor;

@Configuration(proxyBeanMethods = false)
public class HttpSecurityConfig {
    private static final String API = "/api/v1/statements";

    @Bean
    SecurityFilterChain statementHttpChain(HttpSecurity http, AccountAccess access) throws Exception {
        return http.csrf(csrf -> csrf.disable()).cors(cors -> cors.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable()).formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable()).logout(logout -> logout.disable())
                .headers(Customizer.withDefaults())
                .authorizeHttpRequests(requests -> requests
                        // The original REQUEST dispatch was authenticated; streamed CSV completes in an ASYNC dispatch.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .requestMatchers(API + "/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> error(response, 401, "AUTHENTICATION_REQUIRED"))
                        .accessDeniedHandler((request, response, exception) -> error(response, 403, "ACCESS_DENIED")))
                .addFilterBefore(new BearerAccessFilter(access), AnonymousAuthenticationFilter.class).build();
    }

    private static void error(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setHeader("Cache-Control", "no-store");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        // Codes are internal constants; upstream messages are never embedded.
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }

    private static final class BearerAccessFilter extends OncePerRequestFilter {
        private final AccountAccess access;

        private BearerAccessFilter(AccountAccess access) { this.access = access; }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String path = request.getServletPath();
            if (!path.startsWith(API + "/")) {
                chain.doFilter(request, response);
                return;
            }
            response.setHeader("Cache-Control", "no-store");
            List<String> headers = Collections.list(request.getHeaders("Authorization"));
            if (headers.size() != 1 || !headers.getFirst().startsWith("Bearer ")) {
                error(response, 401, "AUTHENTICATION_REQUIRED");
                return;
            }
            try {
                CustomerActor actor = access.authenticate(headers.getFirst().substring(7));
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));
                SecurityContextHolder.setContext(context);
            } catch (StatementProblem problem) {
                error(response, HttpStatuses.of(problem), problem.code());
                return;
            } catch (RuntimeException exception) {
                error(response, 503, "AUTHENTICATION_UNAVAILABLE");
                return;
            }
            try {
                chain.doFilter(request, response);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }
    }
}
