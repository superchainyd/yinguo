package hg

import (
	"context"

	"github.com/beilunyang/openhongguo/sdk"
)

// EpisodePage 只取一页剧集。ListEpisodes 会把上千集全翻完才返回，
// 开播只需要第一页，其余由界面在后台补齐。
func (c *Client) EpisodePage(ctx context.Context, seriesID, cursor string) (Page[Episode], error) {
	page, err := c.sdkClient().ListEpisodes(ctx, seriesID, sdk.EpisodeOptions{Cursor: cursor})
	if err != nil || page == nil {
		return Page[Episode]{}, err
	}
	out := Page[Episode]{Cursor: page.Cursor, HasMore: page.HasMore && page.Cursor != "" && page.Cursor != cursor}
	for _, ep := range page.Items {
		ct := int(ep.ContentType)
		if ct == 0 {
			ct = c.contentType(seriesID)
		}
		// 播放接口按内容类型选路，漏记会取不到地址。
		c.noteContentType(ep.ID, ct)
		out.Items = append(out.Items, Episode{
			ID: ep.ID, Index: ep.Number, Title: ep.Title, Duration: ep.Duration, CoverURL: ep.CoverURL, ContentType: ct,
		})
	}
	return out, nil
}
