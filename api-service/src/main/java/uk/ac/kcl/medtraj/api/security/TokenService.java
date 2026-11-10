package uk.ac.kcl.medtraj.api.security;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import uk.ac.kcl.medtraj.api.config.ApiProperties;
import uk.ac.kcl.medtraj.api.user.AppUser;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TokenService {

    private final JwtEncoder encoder;
    private final ApiProperties props;

    public record IssuedToken(String token, Instant expiresAt) {
    }

    public IssuedToken issue(AppUser user) {
        Instant now = Instant.now();
        Instant expires = now.plus(props.getSecurity().getTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("medtraj")
                .issuedAt(now)
                .expiresAt(expires)
                .subject(user.getUsername())
                .claim("uid", user.getId())
                .claim("roles", user.isAdmin() ? List.of("ADMIN", "USER") : List.of("USER"))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, expires);
    }
}
