// Public APIs available on iOS 10+. Playback & EQ stay in native AVAudioEngine, never in WebKit.
#import <UIKit/UIKit.h>
#import <AVFoundation/AVFoundation.h>
#import <WebKit/WebKit.h>
#import <MediaPlayer/MediaPlayer.h>
#import <ImageIO/ImageIO.h>

static NSUserDefaults *defaults(void) {
    return NSUserDefaults.standardUserDefaults;
}
static NSURL *documents(void) {
    return
        [NSFileManager.defaultManager URLsForDirectory:NSDocumentDirectory inDomains:NSUserDomainMask].firstObject;
}
static NSURL *davCacheDir(void) {
    NSURL *c = [NSFileManager.defaultManager URLsForDirectory:NSCachesDirectory inDomains:NSUserDomainMask].firstObject;
    NSURL *dir = [c URLByAppendingPathComponent:@"webdav" isDirectory:YES];
    [NSFileManager.defaultManager createDirectoryAtURL:dir withIntermediateDirectories:YES attributes:nil error:nil];
    return dir;
}
static NSString *davHash(NSString *s) {
    uint64_t h = 1469598103934665603ULL;
    NSData *d = [s dataUsingEncoding:NSUTF8StringEncoding];
    const uint8_t *p = d.bytes;
    for (NSUInteger i = 0; i < d.length; i++) {
        h ^= p[i];
        h *= 1099511628211ULL;
    }
    return [NSString stringWithFormat:@"%016llx", h];
}
static NSString *davAuth(NSString *user, NSString *pass) {
    if (!user.length) return nil;
    NSData *raw = [[NSString stringWithFormat:@"%@:%@", user, pass ?: @""] dataUsingEncoding:NSUTF8StringEncoding];
    return [@"Basic " stringByAppendingString:[raw base64EncodedStringWithOptions:0]];
}
static NSString *davPathOnly(NSString *href) {
    NSRange r = [href rangeOfString:@"://"];
    if (r.location != NSNotFound) {
        NSRange sl = [href rangeOfString:@"/" options:0 range:NSMakeRange(NSMaxRange(r), href.length - NSMaxRange(r))];
        return sl.location != NSNotFound ? [href substringFromIndex:sl.location] : @"/";
    }
    return href.length ? href : @"/";
}
static BOOL isHexChar(unsigned char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
}
// Idempotent percent-encoding for UTF-8 paths (aligned with NEKOPLAY Dav.kt encPath, PR #310).
static NSString *davEncPath(NSString *s) {
    NSData *d = [s dataUsingEncoding:NSUTF8StringEncoding];
    const unsigned char *b = d.bytes;
    NSMutableString *out = [NSMutableString stringWithCapacity:d.length + 16];
    for (NSUInteger i = 0; i < d.length; i++) {
        unsigned char c = b[i];
        BOOL ok = NO;
        if (c == '%') {
            ok = (i + 2 < d.length && isHexChar(b[i + 1]) && isHexChar(b[i + 2]));
        } else {
            ok = (c >= '!' && c <= '~' && strchr("\"<>^`{|}", (char)c) == NULL);
        }
        if (ok)
            [out appendFormat:@"%c", c];
        else
            [out appendFormat:@"%%%02X", c];
    }
    return out;
}
static NSString *davNorm(NSString *p) {
    NSString *d = [davPathOnly(p) stringByRemovingPercentEncoding] ?: davPathOnly(p);
    while (d.length > 1 && [d hasSuffix:@"/"]) d = [d substringToIndex:d.length - 1];
    return d;
}
static NSString *metadata(AVURLAsset *a, NSString *name) {
    return [AVMetadataItem metadataItemsFromArray:a.commonMetadata withKey:name keySpace:AVMetadataKeySpaceCommon]
        .firstObject.stringValue;
}
static NSData *artwork(AVURLAsset *a, NSURL *url, int maxSide) {
    NSData *raw = [AVMetadataItem metadataItemsFromArray:a.commonMetadata
                                                 withKey:AVMetadataCommonKeyArtwork
                                                keySpace:AVMetadataKeySpaceCommon]
                      .firstObject.dataValue;
    if (!raw && url) {
        NSURL *dir = url.URLByDeletingLastPathComponent;
        for (NSString *name in @[ @"cover.jpg", @"folder.jpg", @"cover.png", @"folder.png", @"front.jpg" ]) {
            NSURL *sidecar = [dir URLByAppendingPathComponent:name];
            NSNumber *sz = nil;
            [sidecar getResourceValue:&sz forKey:NSURLFileSizeKey error:nil];
            if (sz && sz.unsignedLongLongValue >= 8 && sz.unsignedLongLongValue <= 8 * 1024 * 1024) {
                raw = [NSData dataWithContentsOfURL:sidecar];
                if (raw) break;
            }
        }
    }
    if (!raw || raw.length > 12 * 1024 * 1024) return nil;
    CGImageSourceRef src = CGImageSourceCreateWithData((__bridge CFDataRef)raw, NULL);
    if (!src) return nil;
    NSDictionary *opt = @{
        (__bridge NSString *)kCGImageSourceCreateThumbnailFromImageAlways : @YES,
        (__bridge NSString *)kCGImageSourceThumbnailMaxPixelSize : @(maxSide)
    };
    CGImageRef img = CGImageSourceCreateThumbnailAtIndex(src, 0, (__bridge CFDictionaryRef)opt);
    CFRelease(src);
    if (!img) return nil;
    NSData *result = UIImageJPEGRepresentation([UIImage imageWithCGImage:img], .8);
    CGImageRelease(img);
    return result;
}

@interface DavParser : NSObject <NSXMLParserDelegate> {
    NSString *reqNorm;
    BOOL inResp, inHref, isDir;
    NSMutableString *hrefBuf;
    NSMutableArray *dirs, *files;
}
- (NSArray *)parseData:(NSData *)data reqPath:(NSString *)path;
@end

@implementation DavParser
- (NSArray *)parseData:(NSData *)data reqPath:(NSString *)path {
    reqNorm = davNorm(path);
    dirs = [NSMutableArray array];
    files = [NSMutableArray array];
    NSXMLParser *p = [[NSXMLParser alloc] initWithData:data];
    p.shouldProcessNamespaces = YES;
    p.delegate = self;
    [p parse];
    return [dirs arrayByAddingObjectsFromArray:files];
}
- (void)parser:(NSXMLParser *)p
    didStartElement:(NSString *)name
       namespaceURI:(NSString *)ns
      qualifiedName:(NSString *)q
         attributes:(NSDictionary *)attrs {
    NSString *tag = name.lowercaseString;
    if ([tag isEqual:@"response"]) {
        inResp = YES;
        isDir = NO;
        hrefBuf = nil;
    } else if (inResp && [tag isEqual:@"href"] && !hrefBuf) {
        inHref = YES;
        hrefBuf = [NSMutableString string];
    } else if (inResp && [tag isEqual:@"collection"]) {
        isDir = YES;
    }
}
- (void)parser:(NSXMLParser *)p foundCharacters:(NSString *)s {
    if (inHref) [hrefBuf appendString:s];
}
- (void)parser:(NSXMLParser *)p didEndElement:(NSString *)name namespaceURI:(NSString *)ns qualifiedName:(NSString *)q {
    NSString *tag = name.lowercaseString;
    if ([tag isEqual:@"href"]) {
        inHref = NO;
    } else if ([tag isEqual:@"response"] && inResp) {
        inResp = NO;
        NSString *raw = [hrefBuf stringByTrimmingCharactersInSet:NSCharacterSet.whitespaceAndNewlineCharacterSet];
        if (!raw.length || [davNorm(raw) caseInsensitiveCompare:reqNorm] == NSOrderedSame) return;
        NSString *pp = davPathOnly(raw);
        if ([pp hasSuffix:@"/"]) isDir = YES;
        NSString *dec = davNorm(pp);
        NSString *itemName = dec.lastPathComponent;
        if (!itemName.length || [itemName isEqual:@"/"]) return;
        if (isDir) {
            [dirs addObject:@{@"name" : itemName, @"href" : pp, @"dir" : @YES}];
        } else {
            NSString *ext = itemName.pathExtension.lowercaseString;
            NSArray *formats = @[ @"mp3", @"wav", @"m4a", @"aac", @"alac", @"caf", @"aiff", @"aif", @"flac", @"mp4" ];
            if ([formats containsObject:ext]) {
                NSString *stem = itemName.stringByDeletingPathExtension;
                NSString *title = stem, *artist = @"WebDAV";
                NSRange sep = [stem rangeOfString:@" - "];
                if (sep.location != NSNotFound && sep.location > 0 && NSMaxRange(sep) < stem.length) {
                    artist = [stem substringToIndex:sep.location];
                    title = [stem substringFromIndex:NSMaxRange(sep)];
                }
                [files addObject:@{
                    @"name" : itemName,
                    @"href" : pp,
                    @"dir" : @NO,
                    @"title" : title,
                    @"artist" : artist,
                    @"format" : ext.uppercaseString
                }];
            }
        }
    }
}
@end

@interface Player : UIViewController <WKNavigationDelegate, WKScriptMessageHandler, UIDocumentPickerDelegate> {
    WKWebView *web;
    AVAudioEngine *engine;
    AVAudioPlayerNode *playerNode;
    AVAudioUnitEQ *eqNode;
    AVAudioFile *audioFile;
    AVAudioFramePosition startFrame;
    NSTimeInterval audioDuration;
    NSUInteger playToken;
    BOOL isPlaying, eqOn, prevDirect;
    int eqBands[10];
    NSArray *tracks, *queue;
    NSMutableArray *history;
    NSMutableDictionary *catalog, *davMap;
    NSString *current, *artKey;
    UIImage *artImage;
    NSInteger mode;
    NSTimeInterval saved;
    NSDate *deadline;
    BOOL ready, scanning, resumeInterrupted, queueChanged, lightTheme;
    int counter;
}
@end

@implementation Player
- (void)viewDidLoad {
    [super viewDidLoad];
    tracks = @[];
    queue = @[];
    catalog = [NSMutableDictionary dictionary];
    davMap = [NSMutableDictionary dictionary];
    history = [NSMutableArray array];
    current = [defaults() stringForKey:@"current"] ?: @"";
    mode = [defaults() integerForKey:@"mode"];
    saved = [defaults() doubleForKey:@"position"];
    [self setupAudioEngine];
    WKWebViewConfiguration *config = [WKWebViewConfiguration new];
    [config.userContentController addScriptMessageHandler:self name:@"neko"];
    web = [[WKWebView alloc] initWithFrame:CGRectZero configuration:config];
    web.navigationDelegate = self;
    web.scrollView.bounces = NO;
    web.opaque = NO;
    web.backgroundColor = UIColor.clearColor;
    self.view.backgroundColor = [UIColor colorWithRed:.145 green:.157 blue:.180 alpha:1];
    self.automaticallyAdjustsScrollViewInsets = NO;
    [self.view addSubview:web];
    [self loadInterface];
    [AVAudioSession.sharedInstance setCategory:AVAudioSessionCategoryPlayback error:nil];
    NSNotificationCenter *nc = NSNotificationCenter.defaultCenter;
    [nc addObserver:self selector:@selector(interrupted:) name:AVAudioSessionInterruptionNotification object:nil];
    [nc addObserver:self selector:@selector(route:) name:AVAudioSessionRouteChangeNotification object:nil];
    [nc addObserver:self selector:@selector(background:) name:UIApplicationDidEnterBackgroundNotification object:nil];
    [nc addObserver:self selector:@selector(entered:) name:UIApplicationDidBecomeActiveNotification object:nil];
    [self commands];
    [NSTimer scheduledTimerWithTimeInterval:.35 target:self selector:@selector(poll:) userInfo:nil repeats:YES];
}
- (void)setupAudioEngine {
    engine = [AVAudioEngine new];
    playerNode = [AVAudioPlayerNode new];
    eqNode = [[AVAudioUnitEQ alloc] initWithNumberOfBands:10];
    static const float freqs[10] = {31.f, 62.f, 125.f, 250.f, 500.f, 1000.f, 2000.f, 4000.f, 8000.f, 16000.f};
    for (int i = 0; i < 10; i++) {
        AVAudioUnitEQFilterParameters *b = eqNode.bands[i];
        b.filterType = i == 0 ? AVAudioUnitEQFilterTypeLowShelf
                       : i == 9 ? AVAudioUnitEQFilterTypeHighShelf
                                : AVAudioUnitEQFilterTypeParametric;
        b.frequency = freqs[i];
        b.bandwidth = 1.0f;
        b.gain = 0.0f;
        b.bypass = YES;
    }
    eqNode.bypass = YES;
    [engine attachNode:playerNode];
    [engine attachNode:eqNode];
    [engine connect:playerNode to:eqNode format:nil];
    [engine connect:eqNode to:engine.mainMixerNode format:nil];
}
- (void)applyEq {
    eqNode.bypass = !eqOn;
    for (int i = 0; i < 10; i++) {
        AVAudioUnitEQFilterParameters *b = eqNode.bands[i];
        b.bypass = !eqOn;
        b.gain = eqOn ? (float)MAX(-12, MIN(12, eqBands[i])) : 0.0f;
    }
}
static double i64ToDouble(int64_t v) {
    if (v <= 0) return 0.0;
    uint32_t hi = (uint32_t)((uint64_t)v >> 32);
    uint32_t lo = (uint32_t)((uint64_t)v & 0xffffffffU);
    return (double)hi * 4294967296.0 + (double)lo;
}
static int64_t doubleToI64(double d) {
    if (d <= 0.0) return 0;
    uint32_t hi = (uint32_t)(d / 4294967296.0);
    uint32_t lo = (uint32_t)(d - (double)hi * 4294967296.0);
    return ((int64_t)hi << 32) | (int64_t)lo;
}
- (NSTimeInterval)currentSeconds {
    if (!audioFile) return saved;
    if (isPlaying && playerNode.isPlaying) {
        AVAudioTime *nt = playerNode.lastRenderTime;
        AVAudioTime *pt = nt ? [playerNode playerTimeForNodeTime:nt] : nil;
        if (pt && pt.sampleTime >= 0) {
            double sec = i64ToDouble(startFrame + pt.sampleTime) / audioFile.processingFormat.sampleRate;
            return MAX(0.0, MIN(audioDuration, sec));
        }
    }
    return saved;
}
- (void)scheduleFrom:(NSTimeInterval)sec playNow:(BOOL)playNow {
    if (!audioFile) return;
    double sr = audioFile.processingFormat.sampleRate;
    AVAudioFramePosition frame = doubleToI64(MAX(0.0, MIN(audioDuration, sec)) * sr);
    if (frame >= audioFile.length) frame = MAX(0, audioFile.length - 1);
    AVAudioFrameCount rem = (AVAudioFrameCount)(audioFile.length - frame);
    playToken++;
    NSUInteger token = playToken;
    [playerNode stop];
    startFrame = frame;
    saved = i64ToDouble(frame) / sr;
    if (rem > 0) {
        [playerNode scheduleSegment:audioFile
                      startingFrame:frame
                         frameCount:rem
                             atTime:nil
                  completionHandler:^{
                    dispatch_async(dispatch_get_main_queue(), ^{
                      if (token != self->playToken || !self->isPlaying) return;
                      self->isPlaying = NO;
                      self->saved = self->audioDuration;
                      [self step:1 ended:YES];
                    });
                  }];
    }
    if (playNow) {
        [AVAudioSession.sharedInstance setActive:YES error:nil];
        if (!engine.isRunning) [engine startAndReturnError:nil];
        [playerNode play];
        isPlaying = YES;
    } else {
        isPlaying = NO;
    }
}
- (NSURL *)fileURLForKey:(NSString *)key {
    if (!key.length) return nil;
    if ([key hasPrefix:@"dav:"]) {
        NSDictionary *info = davMap[key];
        NSString *ext = info[@"ext"] ?: @"bin";
        return [davCacheDir() URLByAppendingPathComponent:[NSString stringWithFormat:@"%@.%@", [key substringFromIndex:4], ext]];
    }
    return [documents() URLByAppendingPathComponent:key];
}
- (void)loadInterface {
    NSURL *url = [NSBundle.mainBundle URLForResource:@"index" withExtension:@"html" subdirectory:@"ui"];
    ready = NO;
    [web loadFileURL:url allowingReadAccessToURL:url.URLByDeletingLastPathComponent];
}
- (void)webViewWebContentProcessDidTerminate:(WKWebView *)view {
    [self loadInterface];
}
- (void)webView:(WKWebView *)v
    decidePolicyForNavigationAction:(WKNavigationAction *)action
                    decisionHandler:(void (^)(WKNavigationActionPolicy))decision {
    NSURL *url = action.request.URL;
    NSString *file = [NSBundle.mainBundle pathForResource:@"index" ofType:@"html" inDirectory:@"ui"];
    decision(url.isFileURL && [url.path isEqual:file] ? WKNavigationActionPolicyAllow
                                                      : WKNavigationActionPolicyCancel);
}
- (UIStatusBarStyle)preferredStatusBarStyle {
    return lightTheme ? UIStatusBarStyleDefault : UIStatusBarStyleLightContent;
}
- (void)applyTheme:(BOOL)light name:(NSString *)theme {
    lightTheme = light;
    BOOL ytm = [theme isEqual:@"ytm"];
    self.view.backgroundColor = light ? [UIColor colorWithRed:.80 green:.87 blue:.90 alpha:1]
                                      : ytm ? [UIColor colorWithRed:.094 green:.094 blue:.094 alpha:1]
                                            : [UIColor colorWithRed:.145 green:.157 blue:.180 alpha:1];
    [self setNeedsStatusBarAppearanceUpdate];
}
- (void)viewDidLayoutSubviews {
    [super viewDidLayoutSubviews];
    CGRect frame = self.view.bounds;
    if ([self.view respondsToSelector:NSSelectorFromString(@"safeAreaInsets")]) {
        UIEdgeInsets inset = [[self.view valueForKey:@"safeAreaInsets"] UIEdgeInsetsValue];
        frame = UIEdgeInsetsInsetRect(frame, inset);
    } else {
        CGFloat top = self.topLayoutGuide.length, bottom = self.bottomLayoutGuide.length;
        frame.origin.y += top;
        frame.size.height -= top + bottom;
    }
    web.frame = frame;
}
- (void)emit:(NSDictionary *)payload {
    if (!ready || UIApplication.sharedApplication.applicationState == UIApplicationStateBackground) return;
    NSData *json = [NSJSONSerialization dataWithJSONObject:payload options:0 error:nil];
    if (!json) return;
    NSString *str = [[NSString alloc] initWithData:json encoding:NSUTF8StringEncoding];
    str = [str stringByReplacingOccurrencesOfString:@"\u2028" withString:@"\\u2028"];
    str = [str stringByReplacingOccurrencesOfString:@"\u2029" withString:@"\\u2029"];
    [web evaluateJavaScript:[NSString stringWithFormat:@"window.Lite && Lite.receive(%@)", str]
          completionHandler:nil];
}
- (void)message:(NSString *)text {
    [self emit:@{@"type" : @"message", @"text" : text}];
}
- (void)store {
    if (![current hasPrefix:@"dav:"]) {
        [defaults() setObject:current forKey:@"current"];
        [defaults() setDouble:[self currentSeconds] forKey:@"position"];
    }
    if (queueChanged) {
        NSMutableArray *localQ = [NSMutableArray array];
        for (NSString *k in queue)
            if (![k hasPrefix:@"dav:"]) [localQ addObject:k];
        [defaults() setObject:localQ forKey:@"queue"];
        queueChanged = NO;
    }
}
- (void)background:(NSNotification *)note {
    [self store];
}
- (void)tick {
    NSTimeInterval seconds = [self currentSeconds];
    [self emit:@{
        @"type" : @"status",
        @"id" : current,
        @"pos" : @(seconds * 1000),
        @"ms" : audioFile ? @(audioDuration * 1000) : (catalog[current][@"ms"] ?: @0),
        @"playing" : @(isPlaying),
        @"mode" : @(mode),
        @"sleep" : @(MAX(0, deadline.timeIntervalSinceNow * 1000))
    }];
}
- (void)poll:(NSTimer *)timer {
    if (deadline && deadline.timeIntervalSinceNow <= 0) {
        deadline = nil;
        [self pause];
    }
    if (isPlaying && ++counter >= 15) {
        [self store];
        counter = 0;
    }
    if (isPlaying || deadline) [self tick];
}
- (void)entered:(NSNotification *)note {
    if (ready) {
        [self publish];
        [self emit:@{@"type" : @"resume"}];
        [self detail:current];
    }
}
- (void)publish {
    [self emit:@{
        @"type" : @"library",
        @"tracks" : tracks,
        @"queue" : queue,
        @"platform" : @"ios",
        @"prefs" : [defaults() stringForKey:@"prefs"] ?: @""
    }];
    [self tick];
}
- (void)scan {
    if (scanning) return;
    scanning = YES;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
      NSArray *formats = @[ @"mp3", @"wav", @"m4a", @"aac", @"alac", @"caf", @"aiff", @"aif", @"flac", @"mp4" ];
      NSMutableArray *result = [NSMutableArray array];
      NSMutableDictionary *files = [NSMutableDictionary dictionary];
      NSURL *root = documents().URLByResolvingSymlinksInPath;
      NSString *prefix = [root.path stringByAppendingString:@"/"];
      NSDirectoryEnumerator *dir =
          [NSFileManager.defaultManager enumeratorAtURL:root
                             includingPropertiesForKeys:@[ NSURLIsRegularFileKey, NSURLIsSymbolicLinkKey ]
                                                options:NSDirectoryEnumerationSkipsHiddenFiles
                                           errorHandler:nil];
      for (NSURL *url in dir)
          @autoreleasepool {
              NSNumber *link = nil;
              [url getResourceValue:&link forKey:NSURLIsSymbolicLinkKey error:nil];
              if (link.boolValue || [url.URLByDeletingLastPathComponent.lastPathComponent isEqual:@"Inbox"])
                  continue;
              NSString *ext = url.pathExtension.lowercaseString;
              if (![formats containsObject:ext]) continue;
              NSNumber *regular = nil;
              if (![url getResourceValue:&regular forKey:NSURLIsRegularFileKey error:nil] || !regular.boolValue)
                  continue;
              NSString *resolved = url.URLByResolvingSymlinksInPath.path;
              if (![resolved hasPrefix:prefix]) continue;
              NSString *key = [resolved substringFromIndex:prefix.length];
              AVURLAsset *asset = [AVURLAsset URLAssetWithURL:url options:nil];
              double duration = CMTimeGetSeconds(asset.duration);
              NSDictionary *item = @{
                  @"id" : key,
                  @"title" : metadata(asset, AVMetadataCommonKeyTitle)
                      ?: url.lastPathComponent.stringByDeletingPathExtension,
                  @"artist" : metadata(asset, AVMetadataCommonKeyArtist) ?: @"未知歌手",
                  @"album" : metadata(asset, AVMetadataCommonKeyAlbumName) ?: @"",
                  @"format" : ext.uppercaseString,
                  @"ms" : @(isfinite(duration) ? duration * 1000 : 0)
              };
              files[key] = item;
              [result addObject:item];
          }
      [result sortUsingDescriptors:@[ [NSSortDescriptor
                                       sortDescriptorWithKey:@"title"
                                                   ascending:YES
                                                    selector:@selector(localizedCaseInsensitiveCompare:)] ]];
      dispatch_async(dispatch_get_main_queue(), ^{
        self->scanning = NO;
        self->tracks = result;
        NSMutableDictionary *merged = [files mutableCopy];
        for (NSString *k in self->davMap) {
            if (self->catalog[k]) merged[k] = self->catalog[k];
        }
        self->catalog = merged;
        NSArray *old = self->queue.count ? self->queue : [defaults() arrayForKey:@"queue"];
        [self setOrder:old];
        if (!self->queue.count) self->queue = [result valueForKey:@"id"];
        if (!self->catalog[self->current]) {
            self->playToken++;
            [self->playerNode stop];
            self->audioFile = nil;
            self->isPlaying = NO;
            self->current = @"";
            self->saved = 0;
            MPNowPlayingInfoCenter.defaultCenter.nowPlayingInfo = nil;
        }
        [self publish];
        [self detail:self->current];
      });
    });
}
- (void)setOrder:(NSArray *)keys {
    NSMutableOrderedSet *ok = [NSMutableOrderedSet orderedSet];
    for (NSString *key in keys)
        if (catalog[key]) [ok addObject:key];
    queue = ok.array;
    queueChanged = YES;
    [history removeAllObjects];
}
- (void)detail:(NSString *)key {
    [self image:key small:NO];
}
- (void)image:(NSString *)key small:(BOOL)small {
    if (!catalog[key]) return;
    NSURL *url = [self fileURLForKey:key];
    if (!url) return;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
      if (![NSFileManager.defaultManager fileExistsAtPath:url.path]) return;
      NSURL *sidecar = [url.URLByDeletingPathExtension URLByAppendingPathExtension:@"lrc"];
      NSNumber *size = nil;
      [sidecar getResourceValue:&size forKey:NSURLFileSizeKey error:nil];
      NSString *lrc = nil;
      if (!small && size && size.unsignedLongLongValue < 524288) {
          lrc = [NSString stringWithContentsOfURL:sidecar encoding:NSUTF8StringEncoding error:nil];
          if (!lrc) {
              NSStringEncoding gb = CFStringConvertEncodingToNSStringEncoding(kCFStringEncodingGB_18030_2000);
              lrc = [NSString stringWithContentsOfURL:sidecar encoding:gb error:nil];
          }
      }
      NSData *data = artwork([AVURLAsset URLAssetWithURL:url options:nil], url, small ? 160 : 640);
      UIImage *img = (!small && data) ? [UIImage imageWithData:data] : nil;
      dispatch_async(dispatch_get_main_queue(), ^{
        if (!small && ![self->current isEqual:key]) return;
        if (!small) {
            self->artKey = key;
            self->artImage = img;
            if (self->audioFile) [self updateNow];
        }
        [self emit:@{
            @"type" : small ? @"thumb" : @"detail",
            @"id" : key,
            @"cover" : [data base64EncodedStringWithOptions:0] ?: @"",
            @"lrc" : lrc ?: @""
        }];
      });
    });
}
- (void)updateNow {
    if (!catalog[current]) return;
    NSDictionary *t = catalog[current];
    NSMutableDictionary *info = [@{
        MPMediaItemPropertyTitle : t[@"title"],
        MPMediaItemPropertyArtist : t[@"artist"],
        MPMediaItemPropertyAlbumTitle : t[@"album"],
        MPMediaItemPropertyPlaybackDuration : @(audioDuration),
        MPNowPlayingInfoPropertyElapsedPlaybackTime : @([self currentSeconds]),
        MPNowPlayingInfoPropertyPlaybackRate : @(isPlaying ? 1 : 0)
    } mutableCopy];
    UIImage *img = [current isEqual:artKey] ? artImage : nil;
    if (img) {
        info[MPMediaItemPropertyArtwork] =
            [[MPMediaItemArtwork alloc] initWithBoundsSize:img.size
                                            requestHandler:^UIImage *(CGSize size) {
                                              return img;
                                            }];
    }
    MPNowPlayingInfoCenter.defaultCenter.nowPlayingInfo = info;
    [self store];
    [self tick];
}
- (void)pause {
    saved = [self currentSeconds];
    isPlaying = NO;
    playToken++;
    [playerNode stop];
    [self updateNow];
}
- (void)resume {
    if (!audioFile) {
        if (catalog[current]) [self open:current position:saved];
        return;
    }
    [self scheduleFrom:saved playNow:YES];
    [self updateNow];
}
- (void)openLocalURL:(NSURL *)url position:(NSTimeInterval)pos {
    NSError *err = nil;
    AVAudioFile *file = [[AVAudioFile alloc] initForReading:url error:&err];
    if (!file || file.length <= 0) {
        audioFile = nil;
        isPlaying = NO;
        [self message:@"当前系统无法解码此音频"];
        MPNowPlayingInfoCenter.defaultCenter.nowPlayingInfo = nil;
        [self tick];
        return;
    }
    playToken++;
    [playerNode stop];
    [engine disconnectNodeOutput:playerNode];
    [engine connect:playerNode to:eqNode format:file.processingFormat];
    [engine connect:eqNode to:engine.mainMixerNode format:nil];
    audioFile = file;
    audioDuration = i64ToDouble(file.length) / file.processingFormat.sampleRate;
    [self applyEq];
    [self scheduleFrom:pos playNow:YES];
    [self updateNow];
}
- (void)pruneDavCache {
    NSURL *dir = davCacheDir();
    NSArray<NSURL *> *items =
        [NSFileManager.defaultManager contentsOfDirectoryAtURL:dir
                                    includingPropertiesForKeys:@[ NSURLFileSizeKey, NSURLContentModificationDateKey ]
                                                       options:0
                                                         error:nil];
    unsigned long long total = 0;
    for (NSURL *u in items) {
        NSNumber *sz = nil;
        [u getResourceValue:&sz forKey:NSURLFileSizeKey error:nil];
        total += sz.unsignedLongLongValue;
    }
    if (total <= 256ULL * 1024 * 1024) return;
    NSArray<NSURL *> *sorted = [items sortedArrayUsingComparator:^NSComparisonResult(NSURL *a, NSURL *b) {
      NSDate *da = nil, *db = nil;
      [a getResourceValue:&da forKey:NSURLContentModificationDateKey error:nil];
      [b getResourceValue:&db forKey:NSURLContentModificationDateKey error:nil];
      return [da ?: NSDate.distantPast compare:db ?: NSDate.distantPast];
    }];
    for (NSURL *u in sorted) {
        if (total <= 192ULL * 1024 * 1024) break;
        NSNumber *sz = nil;
        [u getResourceValue:&sz forKey:NSURLFileSizeKey error:nil];
        if ([NSFileManager.defaultManager removeItemAtURL:u error:nil]) total -= sz.unsignedLongLongValue;
    }
}
- (void)downloadDav:(NSDictionary *)info
               href:(NSString *)href
             toFile:(NSURL *)dest
         completion:(void (^)(BOOL ok))done {
    NSURL *base = [NSURL URLWithString:info[@"url"] ?: @""];
    if (!base.scheme || !base.host) {
        done(NO);
        return;
    }
    NSURLComponents *comp = [NSURLComponents new];
    comp.scheme = base.scheme;
    comp.host = base.host;
    comp.port = base.port;
    comp.percentEncodedPath = davEncPath(davPathOnly(href));
    NSURL *target = comp.URL;
    if (!target) {
        done(NO);
        return;
    }
    NSMutableURLRequest *req = [NSMutableURLRequest requestWithURL:target];
    req.timeoutInterval = 25;
    NSString *auth = davAuth(info[@"user"], info[@"pass"]);
    if (auth) [req setValue:auth forHTTPHeaderField:@"Authorization"];
    [[NSURLSession.sharedSession
        downloadTaskWithRequest:req
              completionHandler:^(NSURL *loc, NSURLResponse *resp, NSError *err) {
                NSInteger code = ((NSHTTPURLResponse *)resp).statusCode;
                BOOL ok = !err && loc && code >= 200 && code < 300;
                if (ok) {
                    NSFileManager *fm = NSFileManager.defaultManager;
                    if ([fm fileExistsAtPath:dest.path]) [fm removeItemAtURL:dest error:nil];
                    ok = [fm moveItemAtURL:loc toURL:dest error:nil];
                }
                dispatch_async(dispatch_get_main_queue(), ^{
                  done(ok);
                });
              }] resume];
}
- (void)open:(NSString *)key position:(NSTimeInterval)pos {
    if (!catalog[key]) return;
    playToken++;
    [playerNode stop];
    audioFile = nil;
    isPlaying = NO;
    current = key;
    if (![current isEqual:artKey]) {
        artKey = nil;
        artImage = nil;
    }
    saved = 0;
    NSURL *url = [self fileURLForKey:key];
    if ([key hasPrefix:@"dav:"]) {
        NSDictionary *info = davMap[key];
        if (!info) return;
        if ([NSFileManager.defaultManager fileExistsAtPath:url.path]) {
            [self openLocalURL:url position:pos];
            [self detail:key];
            return;
        }
        [self tick];
        [self downloadDav:info
                     href:info[@"href"]
                   toFile:url
               completion:^(BOOL ok) {
                 if (![self->current isEqual:key]) return;
                 if (!ok) {
                     [self message:@"下载网盘音频失败"];
                     [self tick];
                     return;
                 }
                 [self pruneDavCache];
                 [self openLocalURL:url position:pos];
                 NSString *href = info[@"href"];
                 NSRange dot = [href rangeOfString:@"." options:NSBackwardsSearch];
                 NSRange sl = [href rangeOfString:@"/" options:NSBackwardsSearch];
                 if (dot.location != NSNotFound && (sl.location == NSNotFound || dot.location > sl.location)) {
                     NSString *lrcHref = [[href substringToIndex:dot.location] stringByAppendingString:@".lrc"];
                     NSURL *lrcDest = [url.URLByDeletingPathExtension URLByAppendingPathExtension:@"lrc"];
                     if (![NSFileManager.defaultManager fileExistsAtPath:lrcDest.path]) {
                         [self downloadDav:info
                                      href:lrcHref
                                    toFile:lrcDest
                                completion:^(BOOL lrcOk) {
                                  if ([self->current isEqual:key]) [self detail:key];
                                }];
                     } else {
                         [self detail:key];
                     }
                 } else {
                     [self detail:key];
                 }
               }];
        return;
    }
    [self openLocalURL:url position:pos];
}
- (void)step:(NSInteger)delta ended:(BOOL)ended {
    if (delta < 0 && !ended && !prevDirect && [self currentSeconds] > 3.0) {
        [self scheduleFrom:0 playNow:isPlaying];
        [self updateNow];
        return;
    }
    NSInteger count = queue.count;
    if (!count) return;
    NSInteger i = [queue indexOfObject:current];
    if (i == NSNotFound) i = 0;
    if (mode == 2 && count > 1) {
        if (delta < 0 && history.count) {
            i = [history.lastObject integerValue];
            [history removeLastObject];
        } else {
            [history addObject:@(i)];
            if (history.count > 100) [history removeObjectAtIndex:0];
            i += 1 + arc4random_uniform((uint32_t)count - 1);
            if (i >= count) i -= count;
        }
    } else if (!(ended && mode == 1)) {
        i += delta;
        if (i < 0) i = count - 1;
        if (i >= count) i = 0;
    }
    [self open:queue[i] position:0];
}
- (void)route:(NSNotification *)note {
    if ([note.userInfo[AVAudioSessionRouteChangeReasonKey] integerValue] ==
        AVAudioSessionRouteChangeReasonOldDeviceUnavailable)
        dispatch_async(dispatch_get_main_queue(), ^{
          [self pause];
        });
}
- (void)interrupted:(NSNotification *)note {
    NSInteger kind = [note.userInfo[AVAudioSessionInterruptionTypeKey] integerValue];
    NSInteger opt = [note.userInfo[AVAudioSessionInterruptionOptionKey] integerValue];
    dispatch_async(dispatch_get_main_queue(), ^{
      if (kind == AVAudioSessionInterruptionTypeBegan) {
          self->resumeInterrupted = self->isPlaying;
          [self pause];
      } else if (self->resumeInterrupted && (opt & AVAudioSessionInterruptionOptionShouldResume))
          [self resume];
    });
}
- (void)commands {
    MPRemoteCommandCenter *center = MPRemoteCommandCenter.sharedCommandCenter;
    NSArray *buttons = @[
        center.playCommand, center.pauseCommand, center.togglePlayPauseCommand, center.nextTrackCommand,
        center.previousTrackCommand, center.changePlaybackPositionCommand
    ];
    for (MPRemoteCommand *b in buttons) {
        b.enabled = YES;
        [b addTargetWithHandler:^MPRemoteCommandHandlerStatus(MPRemoteCommandEvent *event) {
          dispatch_async(dispatch_get_main_queue(), ^{
            if (event.command == center.nextTrackCommand)
                [self step:1 ended:NO];
            else if (event.command == center.previousTrackCommand)
                [self step:-1 ended:NO];
            else if (event.command == center.changePlaybackPositionCommand) {
                NSTimeInterval pos = ((MPChangePlaybackPositionCommandEvent *)event).positionTime;
                [self scheduleFrom:pos playNow:self->isPlaying];
                [self updateNow];
            } else if (event.command == center.pauseCommand ||
                       (event.command == center.togglePlayPauseCommand && self->isPlaying))
                [self pause];
            else
                [self resume];
          });
          return MPRemoteCommandHandlerStatusSuccess;
        }];
    }
}
- (BOOL)copyPickedURL:(NSURL *)url error:(NSError **)error {
    NSURL *target = [documents() URLByAppendingPathComponent:url.lastPathComponent];
    NSFileManager *fm = NSFileManager.defaultManager;
    if ([url.pathExtension.lowercaseString isEqual:@"lrc"] && [fm fileExistsAtPath:target.path])
        [fm removeItemAtURL:target error:nil];
    return [fm copyItemAtURL:url toURL:target error:error];
}
- (void)documentPicker:(UIDocumentPickerViewController *)picker didPickDocumentsAtURLs:(NSArray<NSURL *> *)urls {
    int skipped = 0;
    for (NSURL *url in urls) {
        if (![self copyPickedURL:url error:nil]) skipped++;
    }
    if (skipped) [self message:[NSString stringWithFormat:@"已跳过 %d 个重复或不可读的文件", skipped]];
    [self scan];
}
- (void)documentPicker:(UIDocumentPickerViewController *)picker didPickDocumentAtURL:(NSURL *)url {
    NSError *error = nil;
    if (![self copyPickedURL:url error:&error]) {
        [self message:error.localizedDescription];
        return;
    }
    [self scan];
}
- (void)davListURL:(NSString *)urlStr path:(NSString *)relPath user:(NSString *)user pass:(NSString *)pass {
    NSURL *base = [NSURL URLWithString:urlStr ?: @""];
    if (!base.scheme || !base.host) {
        [self emit:@{@"type" : @"davList", @"path" : relPath ?: @"", @"entries" : @[], @"error" : @"WebDAV 地址无效"}];
        return;
    }
    NSURLComponents *comp = [NSURLComponents new];
    comp.scheme = base.scheme;
    comp.host = base.host;
    comp.port = base.port;
    NSString *targetPath = davEncPath(relPath.length ? relPath : (base.path.length ? base.path : @"/"));
    comp.percentEncodedPath = davPathOnly(targetPath);
    NSURL *target = comp.URL ?: base;
    NSMutableURLRequest *req = [NSMutableURLRequest requestWithURL:target];
    req.HTTPMethod = @"PROPFIND";
    req.timeoutInterval = 15;
    [req setValue:@"1" forHTTPHeaderField:@"Depth"];
    [req setValue:@"application/xml; charset=utf-8" forHTTPHeaderField:@"Content-Type"];
    NSString *auth = davAuth(user, pass);
    if (auth) [req setValue:auth forHTTPHeaderField:@"Authorization"];
    req.HTTPBody = [@"<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>"
        dataUsingEncoding:NSUTF8StringEncoding];
    [[NSURLSession.sharedSession
        dataTaskWithRequest:req
          completionHandler:^(NSData *data, NSURLResponse *resp, NSError *err) {
            NSInteger code = ((NSHTTPURLResponse *)resp).statusCode;
            NSString *errorText = @"";
            NSArray *entries = @[];
            if (err)
                errorText = err.localizedDescription;
            else if (code < 200 || code >= 300)
                errorText = [NSString stringWithFormat:@"HTTP %ld", (long)code];
            else
                entries = [[DavParser new] parseData:data reqPath:targetPath];
            dispatch_async(dispatch_get_main_queue(), ^{
              [self emit:@{
                  @"type" : @"davList",
                  @"path" : targetPath,
                  @"entries" : entries,
                  @"error" : errorText
              }];
            });
          }] resume];
}
- (void)userContentController:(WKUserContentController *)c didReceiveScriptMessage:(WKScriptMessage *)msg {
    if (!msg.frameInfo.mainFrame || ![msg.body isKindOfClass:NSDictionary.class]) return;
    NSDictionary *arg = msg.body;
    NSString *action = arg[@"action"];
    NSInteger n = [arg[@"value"] integerValue];
    if ([action isEqual:@"ready"]) {
        ready = YES;
        if (tracks.count)
            [self publish];
        else
            [self scan];
    } else if ([action isEqual:@"save"])
        [defaults() setObject:arg[@"value"] forKey:@"prefs"];
    else if ([action isEqual:@"theme"])
        [self applyTheme:[arg[@"light"] boolValue] name:arg[@"theme"]];
    else if ([action isEqual:@"prevDirect"])
        prevDirect = [arg[@"value"] boolValue];
    else if ([action isEqual:@"eq"]) {
        eqOn = [arg[@"on"] boolValue];
        NSArray *bs = arg[@"bands"];
        if ([bs isKindOfClass:NSArray.class] && bs.count == 10) {
            for (int i = 0; i < 10; i++)
                eqBands[i] = [bs[i] intValue];
        }
        [self applyEq];
    } else if ([action isEqual:@"davList"]) {
        [self davListURL:arg[@"url"] path:arg[@"path"] user:arg[@"user"] pass:arg[@"pass"]];
    } else if ([action isEqual:@"davPlay"]) {
        NSString *url = arg[@"url"] ?: @"", *user = arg[@"user"] ?: @"", *pass = arg[@"pass"] ?: @"";
        NSArray *items = arg[@"items"];
        NSUInteger idx = [arg[@"index"] unsignedIntegerValue];
        if (![items isKindOfClass:NSArray.class] || !items.count) return;
        NSMutableArray *newQueue = [NSMutableArray array], *trackObjs = [NSMutableArray array];
        for (NSDictionary *it in items) {
            NSString *href = it[@"href"];
            if (!href.length) continue;
            NSString *key = [@"dav:" stringByAppendingString:davHash([NSString stringWithFormat:@"%@|%@", url, href])];
            NSString *fmt = it[@"format"] ?: @"AUDIO";
            NSDictionary *song = @{
                @"id" : key,
                @"title" : it[@"title"] ?: it[@"name"] ?: @"WebDAV",
                @"artist" : it[@"artist"] ?: @"WebDAV",
                @"album" : @"WebDAV",
                @"format" : fmt,
                @"ms" : @0
            };
            catalog[key] = song;
            davMap[key] = @{@"url" : url, @"href" : href, @"user" : user, @"pass" : pass, @"ext" : fmt.lowercaseString};
            [newQueue addObject:key];
            [trackObjs addObject:song];
        }
        queue = newQueue;
        [history removeAllObjects];
        [self emit:@{@"type" : @"davQueue", @"tracks" : trackObjs}];
        if (queue.count) [self open:queue[MIN(idx, queue.count - 1)] position:0];
    } else if ([action isEqual:@"scan"])
        [self scan];
    else if ([action isEqual:@"thumb"])
        [self image:arg[@"id"] small:YES];
    else if ([action isEqual:@"detail"])
        [self detail:arg[@"id"]];
    else if ([action isEqual:@"import"]) {
        UIDocumentPickerViewController *picker =
            [[UIDocumentPickerViewController alloc] initWithDocumentTypes:@[ @"public.audio", @"public.data" ]
                                                                   inMode:UIDocumentPickerModeImport];
        if ([picker respondsToSelector:NSSelectorFromString(@"setAllowsMultipleSelection:")]) {
            [picker setValue:@YES forKey:@"allowsMultipleSelection"];
        }
        picker.delegate = self;
        [self presentViewController:picker animated:YES completion:nil];
    } else if ([action isEqual:@"play"] || [action isEqual:@"queue"]) {
        [self setOrder:arg[@"ids"]];
        NSUInteger i = [arg[@"index"] unsignedIntegerValue];
        if ([action isEqual:@"play"] && i < queue.count)
            [self open:queue[i] position:0];
        else
            [self store];
    } else if ([action isEqual:@"toggle"]) {
        if (isPlaying)
            [self pause];
        else
            [self resume];
    } else if ([action isEqual:@"next"])
        [self step:1 ended:NO];
    else if ([action isEqual:@"prev"])
        [self step:-1 ended:NO];
    else if ([action isEqual:@"seek"]) {
        [self scheduleFrom:n / 1000.0 playNow:isPlaying];
        [self updateNow];
    } else if ([action isEqual:@"mode"]) {
        mode = MAX(0, MIN(2, n));
        [history removeAllObjects];
        [defaults() setInteger:mode forKey:@"mode"];
        [self tick];
    } else if ([action isEqual:@"sleep"]) {
        deadline = n ? [NSDate dateWithTimeIntervalSinceNow:n * 60] : nil;
        [self tick];
    }
}
@end

@interface AppDelegate : UIResponder <UIApplicationDelegate>
@property(nonatomic, strong) UIWindow *window;
@end
@implementation AppDelegate
- (BOOL)application:(UIApplication *)application didFinishLaunchingWithOptions:(NSDictionary *)options {
    self.window = [[UIWindow alloc] initWithFrame:UIScreen.mainScreen.bounds];
    self.window.rootViewController = [Player new];
    [self.window makeKeyAndVisible];
    return YES;
}
@end
int main(int argc, char **argv) {
    @autoreleasepool {
        return UIApplicationMain(argc, argv, nil, NSStringFromClass(AppDelegate.class));
    }
}
