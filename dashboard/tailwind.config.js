/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,jsx}'],
  theme: {
    extend: {
      colors: {
        navy: {
          950: '#050814',
          900: '#0a1022',
          850: '#0f172e',
          800: '#16203d',
        },
      },
    },
  },
  plugins: [],
};
