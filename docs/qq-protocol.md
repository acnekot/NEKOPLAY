# QQ 音乐接口说明（净室文档）

这份文档只记录**接口事实**：网关、模块名、方法名、参数名和返回字段。
来源：阅读 luren-dc/QQMusicApi 的提交历史（含 2026-04-02 之后的 GPL 版本）整理而成，**不含其代码**。
NEKOPLAY 的 `Qqm.kt` 只依据本文档和 MIT 时期（v0.4.1 及更早）的实现编写。

## 网关

- `POST https://u.y.qq.com/cgi-bin/musicu.fcg`，JSON 正文：`{"comm": {...}, "req_0": {"module", "method", "param"}}`
- `comm` 用 PC 客户端身份：`ct=19, cv=2201, platform="", chid="0", g_tk, guid`；登录后再带 `uin`、`tmeLoginType`，Cookie 带 `uin / qqmusic_uin / qm_keyst / qqmusic_key`
- 返回 `req_0.code`：0 成功，1000 登录过期，2001 风控
- 安卓身份的版本号在 2026-10 升到 20.9.0.8；QQ 音乐插件 1.12.0 起，只有手机 App 才有的功能用安卓身份，见文末

## 已用接口（MIT 时期即有）

| 功能 | module | method | 关键参数 | 返回 |
|---|---|---|---|---|
| 搜索 | music.search.SearchCgiService | DoSearchForQQMusicDesktop | query, search_type(0 歌 2 专辑 3 歌单), num_per_page, page_num | body.song.list / album.list / songlist.list |
| 歌曲信息 | music.trackInfo.UniformRuleCtrl | CgiGetTrackInfo | mids[], types[], modify_stamp[], ctx, client | tracks[] |
| 播放地址 | music.vkey.GetVkey | UrlGetVkey | uin, filename[], guid, songmid[], songtype[], ctx | midurlinfo[].purl, sip[] |
| 歌词 | music.musichallSong.PlayLyricInfo | GetPlayLyricInfo | songMid, crypt=0, trans=1, qrc=0, type=1 | lyric / trans（base64） |
| 专辑 | music.musichallAlbum.AlbumSongList | GetAlbumSongList | albumMid, begin, num, order | songList[].songInfo |
| 歌单 | music.srfDissInfo.DissInfo | CgiGetDiss | disstid, dirid（我喜欢=201）, song_begin, song_num | songlist[], dirinfo |
| 用户歌单 | music.musicasset.PlaylistBaseRead | GetPlaylistByUin | uin | v_playlist[]（tid, dirId, dirName, songNum, picUrl） |
| 加歌到歌单 | music.musicasset.PlaylistDetailWrite | AddSonglist / DelSonglist | dirId, tid, bFmtUtf8=true, v_songInfo[{songId, songType}] | retCode（80092 = 已存在 / 不存在） |

## GPL 版本新增的接口事实（2026-04 之后）

| 功能 | module | method | 参数 | 说明 |
|---|---|---|---|---|
| 收藏歌曲（我喜欢） | music.musicasset.PlaylistDetailWrite | AddSonglist / DelSonglist | dirId=201，其余同上 | 用数字 songId，不是 mid |
| 新碟上架 | newalbum.NewAlbumServer | get_new_album_info | area, num, start | albums[]：mid, name, singers, release_time；total |
| 收藏专辑 | music.musicasset.AlbumFavWrite | FavAlbum / CancelFavAlbum | v_albumId[]（数字 id） | result, v_failedAlbumId |
| 多风格翻译歌词 | music.musichallSong.PlayLyricInfo | BatchGetMultiStyleTransLyric | songID（数字） | — |
| MV 分类列表 | MvService.MvInfoProServer | GetAllocMvInfo | area, version, order, start, size | — |

其它变化：设备指纹（QIMEI）生成规则改了几轮；安卓 comm 增加 traceid。只用 PC 身份时不受影响。

## 个性化推荐（2026-12 整理）

来源：公开代码搜索里多个第三方客户端对这几个接口的调用写法，只取模块名、方法名、参数名和返回字段，**不含其代码**。都要登录态（comm 带 uin，Cookie 带 qm_keyst）；未登录时 id 99 会回 1000。

| 功能 | module | method | 参数 | 返回 / 说明 |
|---|---|---|---|---|
| 猜你喜欢（个性电台） | mb_track_radio_svr | get_radio_track | id=99, firstplay（第一批 1，之后 0）, num | tracks[]，条目和歌曲信息同形；`pf.radiosvr / GetRadiosonglist` 是其它电台用的，拿 id 99 出的不是个性化结果 |
| 首页推荐流 | music.recommend.RecommendFeed | get_recommend_feed | direction=0, page=1, s_num=0, v_cache=[], v_uniq=[] | v_shelf[].v_niche[].v_card[]：id, type, subtype, title, subtitle, cover, cnt |
| 每日30首 | 同上推荐流 | — | — | subtype=510 或 title 为「每日30首」的卡，id 是当天的歌单 disstid（每天变、按账号不同），再用 CgiGetDiss 取歌 |
| 个性化推荐歌单 | 同上推荐流 | — | — | type=500 且 subtype=0 的卡是歌单；没有时退回 `music.playlist.PlaylistSquare / GetRecommendFeed` |

## 对齐网易云插件用到的接口（2026-12 整理）

来源：qqmusic-api-python（0.4.1 是 MIT，0.9.1 是 GPL）、@yakult-green-tea/qq-music-api（MIT）、qq-music-api、fuo-qqmusic 的公开发布包，只取接口名、参数和返回字段，**不含其代码**。
没有用真账号核对过；插件里对不上时按「没有」处理或报错。都要登录态，「手机版」指 comm 用 `ct=11` 的安卓身份（带 `authst`、`qq`、`tmeLoginType`，不带 QIMEI）。

| 功能 | module | method | 参数 | 返回 / 说明 |
|---|---|---|---|---|
| 歌词 / 用户搜索 | music.search.SearchCgiService | DoSearchForQQMusicMobile | search_type=7 歌词、8 用户，手机版 | body.item_song / body.item_user，用户条目的字段没有资料 |
| 关注的人 / 歌手 / 粉丝 | music.concern.RelationList | GetFollowUserList / GetFollowSingerList / GetFansList | HostUin=加密 uin, From, Size, FromPos（前两个还有 MID=""） | List[]：MID 是歌手，EncUin 是用户；HasMore, LastPos, LockFlag（非 0 是没公开） |
| 会员 | userInfo.VipQueryServer | SRFVipQuery_V2 | uin_list[] | infoMap[uin]：HugeVip=1 超级会员，HugeVip=0 且 iVipFlag=1 绿钻 |
| 会员到期 | VipLogin.VipLoginInter | vip_login_base | — | identity.HugeVipEnd, userinfo.expire |
| 每日30首 | music.srfDissInfo.aiDissInfo | uniform_get_Dissinfo | dirid=202, optype=3, tag=1, userinfo=0 | songlist[] |
| 历史日推 | music.srfDissInfo.aiHistory | get_aiHistoryinfo | tid=0, dirid=202, spec={} 或 {year, month, day, bSet, optime} | items[]：year, month, day；songlist[].track |
| 电台模式 | music.startup.RadioConfig | GetRadioSceneConfigs | — | TopConfigList / RecConfigList / ConfigList：Name, Ext.pool_id |
| 按模式出歌 / 官方电台出歌 | music.radioProxy.MbTrackRadioSvr | get_radio_track | id=99, num=5, ext.scene_id=pool_id；电台传电台 id | tracks[] |
| 官方电台 | music.radio.PfRadioSvr | GetRecRadioList | Offset, PageSize | Radios[]：ID, Title, BgPicUrl |
| 不喜欢 | music.feedback.FeedbackBlack | AddDislike | Songs[{ID}] | Retcode |
| 接着放相似的歌 | music.recommend.AutoPlayServer | GetAutoPlayList | vecSong[数字 id], amount, from=8 | vecSong[].track |
| 最近播放 | music.musicasset.PlayRecentlyRead | GetPlayRecentlyInfo | type=2, updateTime=0 | data.songList[]：lastTime, listenCnt；没有时内层 code=-300 |
| 听歌周榜 | music.individuation.ListenReportSvr | GetRank | type=2（1 日 3 月 4 去年）, version=v2 | rank[]：track, listenCnt，只有自己的 |
| 云盘列表 | music.WeiyunMusic.WeiyunMusicRead | GetMatchAudio | uin, page_no, page_size=2000 | info_list[].song_info, has_more |
| 建 / 删歌单 | music.musicasset.PlaylistBaseWrite | AddPlaylist / DelPlaylist | dirName / dirId | retCode, result.tid, result.dirId |
| 读歌单资料 | music.srfDissInfo.aiDissInfo | uniform_get_Dissinfo | dirid=目录号 | dirinfo：title, desc, picurl, picurl2, tag[], dir_show |
| 改歌单资料 | music.musicasset.PlaylistBaseWrite | EditPlaylist | dirId, mask=95, dirNewName, dirNewDesc, dirNewPicUrl, dirNewPicUrl2, dirNewtaglist, dirShow | 要整份提交；名字最多 20 字 |
| 歌单排序 | music.musicasset.PlaylistDetailWrite | SeqSonglist | dirId, tid, v_songPair[{songId, songType}] | 要交整张歌单 |
| 收藏歌单 | music.musicasset.PlaylistFavWrite | FavPlaylist / CancelFavPlaylist | uin, v_playlistId[] | result, v_failedPlaylistId |
| 有没有收藏 | music.musicasset.PlaylistFavRead | IsPlaylistFan | v_tid[] | m_fan{id: bool} |
| 发评论 | music.globalComment.CommentWriteServer | AddComment | Content, BizType=1, BizId, RepliedCmId | SubCode, Msg, VerifyUrl |
| 看私信 | music.privateMsg.PrivateMsgRead | GetSessionList / GetMessage | last_id, order=1, size；对话用 session_id | sessions[] / messages[]：from_user, time, meta_data；发送用的 msg_type 没有资料 |
| 登录还有没有效 | music.UserInfo.userInfoServer | GetLoginUserInfo | — | 1000 / 104400 / 104401 是失效 |

不走网关的几个（`c.y.qq.com`，带 Cookie 和 g_tk）：收藏的专辑 `/fav/fcgi-bin/fcg_get_profile_order_asset.fcg?reqtype=2`；关注歌手 `/rsc/fcgi-bin/fcg_order_singer_add.fcg`、`_del.fcg?singermid=`；评论点赞 `/base/fcgi-bin/fcg_global_comment_praise_h5.fcg?cmd=1|2&commentid=`。

传歌单封面：`musics.fcg?sign=` 上调 `music.filesys.FileSystem / InitUpload`（BusID=songlist, Files[{FileSha1, FileName, FileSize}]）拿临时签名和存储桶，PUT 到腾讯云 COS，再调 `FinishUpload` 拿图片地址，最后用 EditPlaylist 设上。

微信登录的 musicid 有 19 位，要用 `str_musicid` 按文字存，按数字存会丢精度。

没找到接口或资料不够的：副歌、动态封面、云盘上传、风格日推、签到、改个人资料、关注用户、发私信、一起听。
