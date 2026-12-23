package exchange;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@SpringBootApplication
public class Application {
    public static void main(String[] args) { SpringApplication.run(Application.class, args); }

    private static SecretKeySpec key(String secret) {
        if (secret.length() < 32) throw new IllegalStateException("JWT_SECRET needs 32+ characters");
        return new SecretKeySpec(secret.getBytes(), "HmacSHA256");
    }

    @Bean JwtDecoder decoder(@Value("${JWT_SECRET}") String s) {
        return NimbusJwtDecoder.withSecretKey(key(s)).macAlgorithm(MacAlgorithm.HS256).build();
    }
    @Bean JwtEncoder encoder(@Value("${JWT_SECRET}") String s) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key(s)));
    }
    @Bean BCryptPasswordEncoder passwords() { return new BCryptPasswordEncoder(); }

    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.csrf(c -> c.disable()) // token header only, no cookies
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a.requestMatchers("/auth/**", "/error").permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> {}))
            .build();
    }
}
