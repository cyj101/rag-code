package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.exception.CustomException;
import cn.edu.sit.ragbackend.model.User;
import cn.edu.sit.ragbackend.repository.UserRepository;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 统一解析检索权限。每个 ES 通道必须使用这里返回的 filter，禁止先召回后过滤。
 */
@Component
public class SearchAccessResolver {

    private final UserRepository userRepository;
    private final OrgTagCacheService orgTagCacheService;

    public SearchAccessResolver(UserRepository userRepository,
                                OrgTagCacheService orgTagCacheService) {
        this.userRepository = userRepository;
        this.orgTagCacheService = orgTagCacheService;
    }

    public SearchAccess resolve(String userId) {
        User user;
        try {
            Long userIdLong = Long.parseLong(userId);
            user = userRepository.findById(userIdLong)
                    .orElseThrow(() -> new CustomException(
                            "User not found with ID: " + userId,
                            HttpStatus.NOT_FOUND
                    ));
        } catch (NumberFormatException exception) {
            user = userRepository.findByUsername(userId)
                    .orElseThrow(() -> new CustomException(
                            "User not found: " + userId,
                            HttpStatus.NOT_FOUND
                    ));
        }

        List<String> tags = orgTagCacheService.getUserEffectiveOrgTags(user.getUsername());
        if (tags == null) {
            tags = List.of();
        }
        return new SearchAccess(
                user.getId().toString(),
                List.copyOf(tags),
                buildPermissionFilter(user.getId().toString(), tags),
                false
        );
    }

    public SearchAccess publicOnly() {
        return new SearchAccess(
                null,
                List.of(),
                Query.of(q -> q.term(t -> t.field("public").value(true))),
                true
        );
    }

    private Query buildPermissionFilter(String userDbId, List<String> effectiveTags) {
        return Query.of(q -> q.bool(b -> {
            b.should(s -> s.term(t -> t.field("userId").value(userDbId)));
            b.should(s -> s.term(t -> t.field("public").value(true)));
            if (!effectiveTags.isEmpty()) {
                b.should(s -> s.terms(t -> t.field("orgTag")
                        .terms(tv -> tv.value(effectiveTags.stream()
                                .map(FieldValue::of)
                                .toList()))));
            }
            return b.minimumShouldMatch("1");
        }));
    }

    public record SearchAccess(
            String userDbId,
            List<String> effectiveTags,
            Query filter,
            boolean publicOnly
    ) {
        public SearchAccess {
            effectiveTags = effectiveTags == null ? List.of() : List.copyOf(effectiveTags);
        }
    }
}
