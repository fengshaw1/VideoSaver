// All download and navigation links also work with scripting disabled.
const menu = document.querySelector('.menu');
const nav = document.querySelector('#links');
const compact = window.matchMedia('(max-width: 740px)');

function setMenu(open) {
  menu.hidden = !compact.matches;
  menu.setAttribute('aria-expanded', String(open));
  nav.hidden = compact.matches && !open;
}

setMenu(false);
compact.addEventListener('change', () => setMenu(false));
menu.addEventListener('click', () => setMenu(menu.getAttribute('aria-expanded') !== 'true'));
document.addEventListener('click', event => {
  if (!menu.contains(event.target)) setMenu(false);
});
document.addEventListener('keydown', event => {
  if (event.key === 'Escape' && menu.getAttribute('aria-expanded') === 'true') {
    setMenu(false);
    menu.focus();
  }
});
document.querySelector('header').addEventListener('focusout', event => {
  if (!event.currentTarget.contains(event.relatedTarget)) setMenu(false);
});

const dialog = document.querySelector('dialog');
if (dialog.showModal) {
  document.querySelector('.scan').addEventListener('click', event => {
    event.preventDefault();
    dialog.showModal();
  });
  dialog.querySelector('.close').addEventListener('click', () => dialog.close());
  dialog.addEventListener('click', event => {
    if (event.target === dialog) dialog.close();
  });
}

const screens = document.querySelector('.screens');
const buttons = screens.querySelectorAll('button');
const previews = document.querySelectorAll('#phone img');
screens.hidden = false;
buttons.forEach((button, index) => {
  button.addEventListener('click', () => {
    buttons.forEach((other, i) => {
      other.setAttribute('aria-pressed', String(index === i));
      previews[i].hidden = i !== index;
    });
  });
});
