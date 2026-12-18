package com.tixrush.config;

import com.tixrush.common.InstanceName;
import org.springframework.beans.factory.annotation.Value;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Adds "X-Served-By: app-2" to every response: with several copies behind a load balancer, it shows which
 * copy answered (curl -I a few times and watch it change). The name is tixrush.instance-id.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ServedByFilter extends OncePerRequestFilter {

    private final String copy;

    // The setting itself, not the InstanceName bean: web-only test slices (@WebMvcTest) load filters but
    // not other components.
    public ServedByFilter(@Value("${tixrush.instance-id:local}") String copy) {
        this.copy = new InstanceName(copy).get();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Served-By", copy);
        chain.doFilter(request, response);
    }
}
