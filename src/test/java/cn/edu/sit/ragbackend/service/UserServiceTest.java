package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.AppAuthProperties;
import cn.edu.sit.ragbackend.exception.CustomException;
import cn.edu.sit.ragbackend.model.OrganizationTag;
import cn.edu.sit.ragbackend.model.RegistrationMode;
import cn.edu.sit.ragbackend.model.User;
import cn.edu.sit.ragbackend.repository.OrganizationTagRepository;
import cn.edu.sit.ragbackend.repository.UserRepository;
import cn.edu.sit.ragbackend.utils.PasswordUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private OrganizationTagRepository organizationTagRepository;

    @Mock
    private InviteCodeService inviteCodeService;

    @Mock
    private OrgTagCacheService orgTagCacheService;

    @InjectMocks
    private UserService userService;

    @BeforeEach
    void setUp() {
        AppAuthProperties appAuthProperties = new AppAuthProperties();
        appAuthProperties.getRegistration().setMode(RegistrationMode.OPEN);
        appAuthProperties.getRegistration().setInviteRequired(false);
        ReflectionTestUtils.setField(userService, "appAuthProperties", appAuthProperties);
    }

    @Test
    void registerUserSuccess() {
        User admin = new User();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setRole(User.Role.ADMIN);

        when(userRepository.findByUsername("newuser")).thenReturn(Optional.empty());
        when(userRepository.findAll()).thenReturn(List.of(admin));
        when(organizationTagRepository.existsByTagId(anyString())).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User user = inv.getArgument(0);
            if (user.getId() == null) {
                user.setId(2L);
            }
            return user;
        });
        when(organizationTagRepository.save(any(OrganizationTag.class))).thenAnswer(inv -> inv.getArgument(0));

        userService.registerUser("newuser", "abc123");

        verify(userRepository, times(2)).save(any(User.class));
        verify(organizationTagRepository, times(2)).save(any(OrganizationTag.class));
    }

    @Test
    void registerUserDuplicateUsername() {
        User existing = new User();
        existing.setUsername("newuser");
        when(userRepository.findByUsername("newuser")).thenReturn(Optional.of(existing));

        CustomException exception = assertThrows(CustomException.class,
                () -> userService.registerUser("newuser", "abc123"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Username already exists", exception.getMessage());
    }

    @Test
    void authenticateUserSuccess() {
        User user = new User();
        user.setUsername("alice");
        user.setPassword(PasswordUtil.encode("abc123"));
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));

        assertEquals("alice", userService.authenticateUser("alice", "abc123"));
    }

    @Test
    void authenticateUserWrongPassword() {
        User user = new User();
        user.setUsername("alice");
        user.setPassword(PasswordUtil.encode("abc123"));
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));

        CustomException exception = assertThrows(CustomException.class,
                () -> userService.authenticateUser("alice", "wrongpass"));

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatus());
    }
}
