package com.alien.common.gameplay.entity;

/**
 * Implemented by castes with crawl enter/exit transition clips (queen, harbinger, ravager, empress).
 * {@link CrawlingManager} calls it on the server the tick the crawl state flips and blocks navigation and new attacks
 * for the returned ticks. The animators play the matching clip off the same synced flag, using the same tick constants
 * from the caste's AnimationRefs. Castes without it snap posture instantly. For a leg-loss collapse, CrawlingManager
 * halves the enter duration and the clip plays at double speed.
 */
public interface CrawlPostureTransitionListener {

    /** Length in ticks of this caste's transition clip: enter is the drop clip, exit the rise clip. 0 for no clip. */
    int crawlPostureTransitionTicks(boolean enteringCrawl);
}
