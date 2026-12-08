package edu.guc.link.web;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.URI;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class BrowserSecurityFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'");
        if (request.getRequestURI().startsWith("/api/")) response.setHeader("Cache-Control", "no-store");
        String origin = request.getHeader("Origin");
        if (origin != null && !request.getMethod().equals("GET")) {
            try {
                if (!URI.create(origin).getAuthority().equalsIgnoreCase(request.getHeader("Host"))) {
                    response.sendError(403); return;
                }
            } catch (Exception error) { response.sendError(403); return; }
        }
        chain.doFilter(request, response);
    }
}
