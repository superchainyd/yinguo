package server

// 看看短剧在上游桥接之外补的接口：扫码登录、云端追剧、真人剧/漫剧筛选。
// 单独成文件，合并上游更新时只需保留 server.go 里 registerExtRoutes 那一行。

import (
	"encoding/base64"
	"errors"
	"net/http"
	"strings"
	"sync"

	"douyin/internal/hg"
)

type accountHolder struct {
	mu  sync.Mutex
	svc *hg.AccountService
}

func (s *Server) registerExtRoutes(mux *http.ServeMux) {
	mux.HandleFunc("/api/hg/filter", s.handleHgFilter)
	mux.HandleFunc("/api/hg/episodes", s.handleHgEpisodes)
	mux.HandleFunc("/api/hg/auth/status", s.handleHgAuthStatus)
	mux.HandleFunc("/api/hg/auth/qr", s.handleHgAuthQR)
	mux.HandleFunc("/api/hg/auth/poll", s.handleHgAuthPoll)
	mux.HandleFunc("/api/hg/auth/logout", s.handleHgAuthLogout)
	mux.HandleFunc("/api/hg/favorites", s.handleHgFavorites)
}

func (s *Server) hgAccount() (*hg.AccountService, error) {
	cli, err := s.getHg()
	if err != nil {
		return nil, err
	}
	s.account.mu.Lock()
	defer s.account.mu.Unlock()
	if s.account.svc == nil {
		s.account.svc = hg.NewAccountService(cli)
	}
	return s.account.svc, nil
}

// withAccount 取账号服务；mutating 接口只接受 POST。
func (s *Server) withAccount(w http.ResponseWriter, r *http.Request, mutating bool) *hg.AccountService {
	if mutating && r.Method != http.MethodPost {
		writeError(w, http.StatusMethodNotAllowed, errors.New("method not allowed"))
		return nil
	}
	svc, err := s.hgAccount()
	if err != nil {
		writeError(w, http.StatusInternalServerError, err)
		return nil
	}
	return svc
}

func (s *Server) handleHgFilter(w http.ResponseWriter, r *http.Request) {
	cli, err := s.getHg()
	if err != nil {
		writeError(w, http.StatusInternalServerError, err)
		return
	}
	q := r.URL.Query()
	page, err := cli.ShortFilter(r.Context(), strings.TrimSpace(q.Get("genre")), nil, strings.TrimSpace(q.Get("cursor")))
	if err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"items":   mapHgSeries(page.Items),
		"cursor":  page.Cursor,
		"hasMore": page.HasMore,
	})
}

func (s *Server) handleHgEpisodes(w http.ResponseWriter, r *http.Request) {
	cli, err := s.getHg()
	if err != nil {
		writeError(w, http.StatusInternalServerError, err)
		return
	}
	q := r.URL.Query()
	page, err := cli.EpisodePage(r.Context(), strings.TrimSpace(q.Get("id")), strings.TrimSpace(q.Get("cursor")))
	if err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	items := make([]map[string]any, 0, len(page.Items))
	for _, ep := range page.Items {
		items = append(items, map[string]any{
			"id": ep.ID, "index": ep.Index, "title": ep.Title, "durationMs": ep.Duration.Milliseconds(), "coverUrl": ep.CoverURL,
		})
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items, "cursor": page.Cursor, "hasMore": page.HasMore})
}

func accountJSON(svc *hg.AccountService) map[string]any {
	acc := svc.CurrentAccount()
	return map[string]any{"loggedIn": svc.LoggedIn(), "name": acc.Name, "avatar": acc.AvatarURL}
}

func (s *Server) handleHgAuthStatus(w http.ResponseWriter, r *http.Request) {
	if svc := s.withAccount(w, r, false); svc != nil {
		writeJSON(w, http.StatusOK, accountJSON(svc))
	}
}

func (s *Server) handleHgAuthQR(w http.ResponseWriter, r *http.Request) {
	svc := s.withAccount(w, r, true)
	if svc == nil {
		return
	}
	code, err := svc.QRGenerate(r.Context())
	if err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"id":        code.AttemptID,
		"image":     base64.StdEncoding.EncodeToString(code.ImageBytes),
		"expiresAt": code.ExpiresAt.UnixMilli(),
	})
}

var qrStatusNames = map[hg.QRStatus]string{
	hg.QRWaiting:   "waiting",
	hg.QRScanned:   "scanned",
	hg.QRRefreshed: "refreshed",
	hg.QRExpired:   "expired",
	hg.QRCancelled: "cancelled",
	hg.QRConfirmed: "confirmed",
}

func (s *Server) handleHgAuthPoll(w http.ResponseWriter, r *http.Request) {
	svc := s.withAccount(w, r, false)
	if svc == nil {
		return
	}
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	res, err := svc.QRPoll(r.Context(), id)
	if err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	out := map[string]any{"status": qrStatusNames[res.Status]}
	if len(res.ImageBytes) > 0 {
		out["image"] = base64.StdEncoding.EncodeToString(res.ImageBytes)
	}
	if res.Status == hg.QRConfirmed {
		// 核验并落盘登录态；失败时按失败上报，不能让界面误以为已登录。
		if _, err := svc.QRComplete(r.Context(), id); err != nil {
			writeError(w, http.StatusBadGateway, err)
			return
		}
		out["account"] = accountJSON(svc)
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) handleHgAuthLogout(w http.ResponseWriter, r *http.Request) {
	svc := s.withAccount(w, r, true)
	if svc == nil {
		return
	}
	if err := svc.Logout(); err != nil {
		writeError(w, http.StatusInternalServerError, err)
		return
	}
	writeJSON(w, http.StatusOK, accountJSON(svc))
}

func (s *Server) handleHgFavorites(w http.ResponseWriter, r *http.Request) {
	svc := s.withAccount(w, r, false)
	if svc == nil {
		return
	}
	if !svc.LoggedIn() {
		writeError(w, http.StatusUnauthorized, errors.New("请先登录红果"))
		return
	}
	var (
		favs []hg.CloudFavorite
		err  error
	)
	if r.Method == http.MethodPost {
		var req struct {
			SeriesID string `json:"seriesId"`
			Add      bool   `json:"add"`
		}
		if err := decodeJSON(r, &req); err != nil {
			writeError(w, http.StatusBadRequest, err)
			return
		}
		favs, err = svc.SetCloudFavorite(r.Context(), strings.TrimSpace(req.SeriesID), req.Add)
	} else {
		favs, err = svc.CloudFavorites(r.Context())
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, err)
		return
	}
	list := make([]hg.Series, 0, len(favs))
	for _, f := range favs {
		list = append(list, f.Series)
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": mapHgSeries(list), "cursor": "", "hasMore": false})
}
