package uk.ac.kcl.medtraj.api.security;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import uk.ac.kcl.medtraj.api.user.AppUser;
import uk.ac.kcl.medtraj.api.user.AppUserRepository;

/** Resolves the authenticated user from the JWT and re-checks that the account is still enabled. */
@Service
@RequiredArgsConstructor
public class CurrentUserService {

    private final AppUserRepository users;

    public AppUser require() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        Object uid = jwt.getClaims().get("uid");
        if (!(uid instanceof Number n)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return users.findById(n.longValue())
                .filter(AppUser::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account disabled"));
    }

    public String username() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth == null ? "system" : auth.getName();
    }
}
