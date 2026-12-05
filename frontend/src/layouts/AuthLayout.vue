<template>
  <main class="auth-layout">
    <section class="brand-panel">
      <div class="brand">
        <img class="brand-mark" src="/logo.webp" alt="" />
        <span>TradeSim</span>
      </div>

      <div class="brand-content">
        <div class="eyebrow">SECURITIES SIMULATION</div>

        <h1>理解市场逻辑<br />探索交易实践</h1>

        <p>
          面向证券业务流程的模拟交易平台，
          在不涉及真实资金的环境中探索账户、行情与交易机制。
        </p>

        <div class="features">
          <span>模拟证券交易</span>
          <span>资金与账户管理</span>
          <span>交易业务实践</span>
        </div>
      </div>

      <div class="brand-footer">
        TradeSim · 证券模拟交易系统
      </div>
    </section>

    <section class="form-panel">
      <div class="form-container">
        <slot />
      </div>

      <footer class="form-footer">
        仅用于模拟交易及软件工程学习，不涉及真实资金。
      </footer>
    </section>
  </main>
</template>

<style scoped>
.auth-layout {
  display: grid;
  grid-template-columns: 46% 54%;
  min-height: 100vh;
}

.brand-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  overflow: hidden;
  padding: 48px 56px;
  color: white;
  background:
    radial-gradient(
      ellipse at 100% 80%,
      #2457a6 0%,
      transparent 55%
    ),
    linear-gradient(145deg, #0b1830, #142d53);
}

.brand-panel::after {
  content: "";
  position: absolute;
  width: 480px;
  height: 480px;
  border: 1px solid rgba(255, 255, 255, .1);
  border-radius: 50%;
  right: -240px;
  bottom: -200px;
  pointer-events: none;
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 25px;
  font-weight: 700;
  letter-spacing: 1px;
}

.brand-mark {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  background: #3973ed;
  border-radius: 11px;
}

.eyebrow {
  color: #8bb5ff;
  font-size: 12px;
  letter-spacing: 3px;
  font-weight: 600;
}

h1 {
  font-size: clamp(32px, 3.5vw, 54px);
  line-height: 1.4;
  margin: 22px 0;
}

.brand-content p {
  color: #b6c9e5;
  max-width: 410px;
  line-height: 1.9;
  font-size: 15px;
}

.features {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 32px;
}

.features span {
  font-size: 12px;
  padding: 8px 12px;
  border: 1px solid #ffffff30;
  border-radius: 5px;
}

.brand-footer {
  color: #91a5c2;
  font-size: 13px;
}

.form-panel {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: center;
  align-items: center;
  padding: 64px 32px 90px;
  background: #fff;
}

.form-container {
  width: 100%;
  max-width: 400px;
}

.form-footer {
  position: absolute;
  bottom: 30px;
  left: 20px;
  right: 20px;
  text-align: center;
  font-size: 12px;
  color: #8a96a8;
}

@media (max-width: 800px) {
  .auth-layout {
    grid-template-columns: 1fr;
  }

  .brand-panel {
    min-height: 180px;
    padding: 24px;
  }

  .brand-content h1 {
    font-size: 24px;
    margin-bottom: 0;
  }

  .brand-content p,
  .features,
  .eyebrow,
  .brand-footer {
    display: none;
  }

  .form-panel {
    min-height: 580px;
  }
}
</style>