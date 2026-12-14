package com.mojahid.downloader;

import java.util.ArrayList;
import java.util.List;

/** Video info shown on the format screen. */
public class VideoMeta {
    public String url;            // original link
    public String downloadUrl;    // link actually passed to yt-dlp for download
    public String title;
    public String uploader;
    public String thumbnail;
    public double durationSec;
    public String extractor;
    public boolean isPlaylist;    // link was a playlist: only first video is offered
    public int playlistCount;
    public List<Fmt> formats = new ArrayList<>();
}
