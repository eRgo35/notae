<script lang="ts">
  import { t } from '../lib/i18n';
</script>

<!-- index.html's splash, which this screen takes the place of: the same markup (e2e/splash.spec.ts holds them
     together), styled by index.html's inline style. -->
<main class="splash" aria-busy="true">
  <svg viewBox="0 0 512 512" aria-hidden="true">
    <rect width="512" height="512" fill="#153976" />
    <rect
      x="158"
      y="168"
      width="150"
      height="198"
      rx="14"
      fill="#4e90fb"
      transform="rotate(-9 233 267)"
    />
    <path
      d="M204 138H305L360 193V336A14 14 0 0 1 346 350H204A14 14 0 0 1 190 336V152A14 14 0 0 1 204 138Z"
      fill="#fbfafa"
    />
    <path d="M305 138V179A14 14 0 0 0 319 193H360Z" fill="#5b96fa" />
    <g fill="#2d71f0">
      <ellipse cx="250" cy="302" rx="33" ry="25" transform="rotate(-25 250 302)" />
      <path d="M273 196H288V238C306 240 324 250 330 272C342 222 296 212 288 196Z" />
      <rect x="273" y="196" width="15" height="106" />
    </g>
  </svg>
  <p class="splash-name" role="img" aria-label="Notae">Notæ</p>
  <div class="splash-line"></div>
  <p class="splash-status" role="status">{t('screen_loading')}</p>
</main>
