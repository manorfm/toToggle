package handler

import (
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/gin-gonic/gin"
	"github.com/manorfm/totoogle/internal/app/domain/auth"
	"github.com/manorfm/totoogle/internal/app/domain/entity"
	"github.com/manorfm/totoogle/internal/app/usecase"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

// These are defensive unit checks of synthetic strategy results on the corrected
// handler, not requests to a running service or tests of the local authenticator.
type firstPasswordStrategy struct {
	result *auth.AuthenticationResult
	err    error
	calls  int
}

func (s *firstPasswordStrategy) Authenticate(map[string]interface{}) (*auth.AuthenticationResult, error) {
	s.calls++
	return s.result, s.err
}
func (s *firstPasswordStrategy) GetName() string { return "local" }
func (s *firstPasswordStrategy) IsEnabled() bool { return true }

type firstPasswordUsers struct {
	*usecase.MockUserRepository
	reads   int
	updates int
}

func (r *firstPasswordUsers) GetByID(id string) (*entity.User, error) {
	r.reads++
	return r.MockUserRepository.GetByID(id)
}
func (r *firstPasswordUsers) Update(user *entity.User) error {
	r.updates++
	return r.MockUserRepository.Update(user)
}

type firstPasswordSessions struct {
	*usecase.MockSessionRepository
	creates       int
	invalidations int
}

func (r *firstPasswordSessions) Create(session *entity.Session) error {
	r.creates++
	return r.MockSessionRepository.Create(session)
}
func (r *firstPasswordSessions) DeleteByUserID(id string) error {
	r.invalidations++
	return r.MockSessionRepository.DeleteByUserID(id)
}

func TestChangePasswordFirstTime_SyntheticAuthenticationResults(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, tc := range []struct {
		name     string
		result   *auth.AuthenticationResult
		err      error
		status   int
		response map[string]interface{}
		changes  bool
	}{
		{
			name: "refused without user", result: &auth.AuthenticationResult{Error: "internal refusal detail"},
			status: http.StatusUnauthorized, response: map[string]interface{}{"success": false, "error": "Invalid current password"},
		},
		{
			name: "missing result", status: http.StatusUnauthorized,
			response: map[string]interface{}{"success": false, "error": "Invalid current password"},
		},
		{
			name: "successful result without user", result: &auth.AuthenticationResult{Success: true},
			status: http.StatusUnauthorized, response: map[string]interface{}{"success": false, "error": "Invalid current password"},
		},
		{
			name: "refused with user", result: &auth.AuthenticationResult{User: &entity.User{ID: "unit-user", MustChangePassword: true}},
			status: http.StatusUnauthorized, response: map[string]interface{}{"success": false, "error": "Invalid current password"},
		},
		{
			name: "strategy error", err: errors.New("internal strategy detail"), status: http.StatusUnauthorized,
			response: map[string]interface{}{"success": false, "error": "Invalid current password"},
		},
		{
			name: "strategy error overrides populated result", err: errors.New("internal strategy detail"),
			result: &auth.AuthenticationResult{Success: true, User: &entity.User{ID: "unit-user", MustChangePassword: true}},
			status: http.StatusUnauthorized, response: map[string]interface{}{"success": false, "error": "Invalid current password"},
		},
		{
			name: "authenticated identity mismatch", result: &auth.AuthenticationResult{Success: true, User: &entity.User{ID: "other-unit-user", MustChangePassword: true}},
			status: http.StatusUnauthorized, response: map[string]interface{}{"success": false, "error": "Invalid user data"},
		},
		{
			name: "authenticated change not required", result: &auth.AuthenticationResult{Success: true, User: &entity.User{ID: "unit-user"}},
			status: http.StatusBadRequest, response: map[string]interface{}{"success": false, "error": "Password change not required for this user"},
		},
		{
			name: "authenticated required change", result: &auth.AuthenticationResult{Success: true, User: &entity.User{ID: "unit-user", MustChangePassword: true}},
			status: http.StatusOK, response: map[string]interface{}{"success": true, "message": "Password changed successfully"}, changes: true,
		},
	} {
		t.Run(tc.name, func(t *testing.T) {
			user := &entity.User{ID: "unit-user", Username: "unit-user", Active: true, MustChangePassword: true}
			require.NoError(t, user.SetPassword("unit-current-password"))
			before := *user
			users := &firstPasswordUsers{MockUserRepository: usecase.NewMockUserRepository()}
			users.Users[user.ID] = user
			sessions := &firstPasswordSessions{MockSessionRepository: usecase.NewMockSessionRepository()}
			session := &entity.Session{ID: "unit-session", UserID: user.ID, TokenHash: "unit-session-hash"}
			sessions.Sessions[session.TokenHash] = session
			strategy := &firstPasswordStrategy{result: tc.result, err: tc.err}
			manager := auth.NewAuthManager()
			manager.RegisterStrategy("local", strategy)
			h := NewAuthHandler(usecase.NewAuthUseCase(users, manager, sessions, ""), nil)

			// Only in-memory binding/recording: no router, HTTP client, listener or database.
			w := httptest.NewRecorder()
			c, _ := gin.CreateTestContext(w)
			c.Request = httptest.NewRequest(http.MethodPost, "/", strings.NewReader(`{"user_id":"unit-user","username":"unit-user","current_password":"unit-current-password","new_password":"unit-next-password"}`))
			h.ChangePasswordFirstTime(c)

			assert.Equal(t, tc.status, w.Code)
			var response map[string]interface{}
			require.NoError(t, json.Unmarshal(w.Body.Bytes(), &response))
			assert.Equal(t, tc.response, response)
			assert.Equal(t, 1, strategy.calls)
			assert.Zero(t, sessions.creates, "first password change must not issue an auth session")
			if !tc.changes {
				assert.Zero(t, users.reads, "rejection must stop before password-change usecase")
				assert.Zero(t, users.updates)
				assert.Zero(t, sessions.invalidations)
				assert.Equal(t, before, *user)
				assert.Equal(t, map[string]*entity.Session{session.TokenHash: session}, sessions.Sessions)
				assert.Empty(t, w.Result().Cookies())
				return
			}
			assert.Equal(t, 1, users.reads)
			assert.Equal(t, 1, users.updates)
			assert.Equal(t, 1, sessions.invalidations)
			assert.Empty(t, sessions.Sessions)
			assert.False(t, user.MustChangePassword)
			assert.True(t, user.CheckPassword("unit-next-password"))
			assert.False(t, user.CheckPassword("unit-current-password"))
			before.Password = user.Password
			before.MustChangePassword = false
			assert.Equal(t, before, *user, "unrelated user fields must be preserved")
			cookies := w.Result().Cookies()
			require.Len(t, cookies, 1)
			assert.Equal(t, "password_change_token", cookies[0].Name)
			assert.Empty(t, cookies[0].Value)
			assert.Equal(t, -1, cookies[0].MaxAge)
			assert.True(t, cookies[0].HttpOnly)
		})
	}
}
