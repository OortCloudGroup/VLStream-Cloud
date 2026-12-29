import { phraseCatalog } from './catalog.js'

const locales = ["en-US","zh-CN","es-ES","de-DE","fr-FR","ja-JP","ko-KR","pt-BR","ru-RU","id-ID","tr-TR","ar","fa-IR"]
const localeColumnAliases = { 'ar-EG': 'ar', 'zh-TW': 'zh-CN', 'pcm-NG': 'en-US' }
const names = [
    ["person","人员","Persona","Person","Personne","人","사람","Pessoa","Человек","Orang","Kişi","شخص","شخص"],
    ["bicycle","自行车","Bicicleta","Fahrrad","Vélo","自転車","자전거","Bicicleta","Велосипед","Sepeda","Bisiklet","دراجة هوائية","دوچرخه"],
    ["car","汽车","Automóvil","Auto","Voiture","自動車","자동차","Carro","Автомобиль","Mobil","Otomobil","سيارة","خودرو"],
    ["motorcycle","摩托车","Motocicleta","Motorrad","Moto","オートバイ","오토바이","Motocicleta","Мотоцикл","Sepeda motor","Motosiklet","دراجة نارية","موتورسیکلت"],
    ["airplane","飞机","Avión","Flugzeug","Avion","飛行機","비행기","Avião","Самолёт","Pesawat","Uçak","طائرة","هواپیما"],
    ["bus","公交车","Autobús","Bus","Bus","バス","버스","Ônibus","Автобус","Bus","Otobüs","حافلة","اتوبوس"],
    ["train","火车","Tren","Zug","Train","列車","기차","Trem","Поезд","Kereta api","Tren","قطار","قطار"],
    ["truck","卡车","Camión","Lastwagen","Camion","トラック","트럭","Caminhão","Грузовик","Truk","Kamyon","شاحنة","کامیون"],
    ["boat","船","Barco","Boot","Bateau","船","배","Barco","Лодка","Perahu","Tekne","قارب","قایق"],
    ["traffic light","交通信号灯","Semáforo","Ampel","Feu de circulation","信号機","신호등","Semáforo","Светофор","Lampu lalu lintas","Trafik ışığı","إشارة مرور","چراغ راهنمایی"],
    ["fire hydrant","消防栓","Hidrante","Hydrant","Borne incendie","消火栓","소화전","Hidrante","Пожарный гидрант","Hidran","Yangın musluğu","صنبور إطفاء","شیر آتش‌نشانی"],
    ["stop sign","停车标志","Señal de alto","Stoppschild","Panneau stop","一時停止標識","정지 표지판","Placa de pare","Знак «Стоп»","Rambu berhenti","Dur levhası","علامة توقف","تابلوی ایست"],
    ["parking meter","停车计时器","Parquímetro","Parkuhr","Parcmètre","パーキングメーター","주차 미터기","Parquímetro","Паркомат","Meteran parkir","Parkmetre","عداد مواقف","پارکومتر"],
    ["bench","长椅","Banca","Bank","Banc","ベンチ","벤치","Banco","Скамейка","Bangku","Bank","مقعد","نیمکت"],
    ["bird","鸟","Ave","Vogel","Oiseau","鳥","새","Ave","Птица","Burung","Kuş","طائر","پرنده"],
    ["cat","猫","Gato","Katze","Chat","猫","고양이","Gato","Кошка","Kucing","Kedi","قط","گربه"],
    ["dog","狗","Perro","Hund","Chien","犬","개","Cachorro","Собака","Anjing","Köpek","كلب","سگ"],
    ["horse","马","Caballo","Pferd","Cheval","馬","말","Cavalo","Лошадь","Kuda","At","حصان","اسب"],
    ["sheep","羊","Oveja","Schaf","Mouton","羊","양","Ovelha","Овца","Domba","Koyun","خروف","گوسفند"],
    ["cow","牛","Vaca","Kuh","Vache","牛","소","Vaca","Корова","Sapi","İnek","بقرة","گاو"],
    ["elephant","大象","Elefante","Elefant","Éléphant","ゾウ","코끼리","Elefante","Слон","Gajah","Fil","فيل","فیل"],
    ["bear","熊","Oso","Bär","Ours","クマ","곰","Urso","Медведь","Beruang","Ayı","دب","خرس"],
    ["zebra","斑马","Cebra","Zebra","Zèbre","シマウマ","얼룩말","Zebra","Зебра","Zebra","Zebra","حمار وحشي","گورخر"],
    ["giraffe","长颈鹿","Jirafa","Giraffe","Girafe","キリン","기린","Girafa","Жираф","Jerapah","Zürafa","زرافة","زرافه"],
    ["backpack","背包","Mochila","Rucksack","Sac à dos","リュックサック","배낭","Mochila","Рюкзак","Ransel","Sırt çantası","حقيبة ظهر","کوله‌پشتی"],
    ["umbrella","雨伞","Paraguas","Regenschirm","Parapluie","傘","우산","Guarda-chuva","Зонт","Payung","Şemsiye","مظلة","چتر"],
    ["handbag","手提包","Bolso","Handtasche","Sac à main","ハンドバッグ","핸드백","Bolsa","Сумка","Tas tangan","El çantası","حقيبة يد","کیف دستی"],
    ["tie","领带","Corbata","Krawatte","Cravate","ネクタイ","넥타이","Gravata","Галстук","Dasi","Kravat","ربطة عنق","کراوات"],
    ["suitcase","行李箱","Maleta","Koffer","Valise","スーツケース","여행 가방","Mala","Чемодан","Koper","Bavul","حقيبة سفر","چمدان"],
    ["frisbee","飞盘","Disco volador","Frisbee","Frisbee","フリスビー","원반","Frisbee","Фрисби","Frisbee","Frizbi","قرص طائر","فریزبی"],
    ["skis","双板滑雪板","Esquís","Skier","Skis","スキー板","스키","Esquis","Лыжи","Ski","Kayak","زلاجات","چوب اسکی"],
    ["snowboard","单板滑雪板","Tabla de snowboard","Snowboard","Snowboard","スノーボード","스노보드","Prancha de snowboard","Сноуборд","Papan seluncur salju","Kar tahtası","لوح تزلج على الثلج","اسنوبرد"],
    ["sports ball","球","Pelota","Ball","Ballon","ボール","공","Bola","Мяч","Bola","Top","كرة","توپ"],
    ["kite","风筝","Cometa","Drachen","Cerf-volant","たこ","연","Pipa","Воздушный змей","Layang-layang","Uçurtma","طائرة ورقية","بادبادک"],
    ["baseball bat","棒球棍","Bate de béisbol","Baseballschläger","Batte de baseball","野球バット","야구 방망이","Taco de beisebol","Бейсбольная бита","Pemukul bisbol","Beyzbol sopası","مضرب بيسبول","چوب بیسبال"],
    ["baseball glove","棒球手套","Guante de béisbol","Baseballhandschuh","Gant de baseball","野球グローブ","야구 글러브","Luva de beisebol","Бейсбольная перчатка","Sarung tangan bisbol","Beyzbol eldiveni","قفاز بيسبول","دستکش بیسبال"],
    ["skateboard","滑板","Patineta","Skateboard","Skateboard","スケートボード","스케이트보드","Skate","Скейтборд","Papan luncur","Kaykay","لوح تزلج","اسکیت‌برد"],
    ["surfboard","冲浪板","Tabla de surf","Surfbrett","Planche de surf","サーフボード","서핑보드","Prancha de surfe","Доска для сёрфинга","Papan selancar","Sörf tahtası","لوح ركوب الأمواج","تخته موج‌سواری"],
    ["tennis racket","网球拍","Raqueta de tenis","Tennisschläger","Raquette de tennis","テニスラケット","테니스 라켓","Raquete de tênis","Теннисная ракетка","Raket tenis","Tenis raketi","مضرب تنس","راکت تنیس"],
    ["bottle","瓶子","Botella","Flasche","Bouteille","ボトル","병","Garrafa","Бутылка","Botol","Şişe","زجاجة","بطری"],
    ["wine glass","葡萄酒杯","Copa de vino","Weinglas","Verre à vin","ワイングラス","와인잔","Taça de vinho","Бокал для вина","Gelas anggur","Şarap kadehi","كأس نبيذ","گیلاس شراب"],
    ["cup","杯子","Taza","Tasse","Tasse","カップ","컵","Xícara","Чашка","Cangkir","Fincan","كوب","فنجان"],
    ["fork","叉子","Tenedor","Gabel","Fourchette","フォーク","포크","Garfo","Вилка","Garpu","Çatal","شوكة","چنگال"],
    ["knife","刀","Cuchillo","Messer","Couteau","ナイフ","칼","Faca","Нож","Pisau","Bıçak","سكين","چاقو"],
    ["spoon","勺子","Cuchara","Löffel","Cuillère","スプーン","숟가락","Colher","Ложка","Sendok","Kaşık","ملعقة","قاشق"],
    ["bowl","碗","Tazón","Schüssel","Bol","ボウル","그릇","Tigela","Миска","Mangkuk","Kâse","وعاء","کاسه"],
    ["banana","香蕉","Plátano","Banane","Banane","バナナ","바나나","Banana","Банан","Pisang","Muz","موز","موز"],
    ["apple","苹果","Manzana","Apfel","Pomme","リンゴ","사과","Maçã","Яблоко","Apel","Elma","تفاح","سیب"],
    ["sandwich","三明治","Sándwich","Sandwich","Sandwich","サンドイッチ","샌드위치","Sanduíche","Сэндвич","Roti lapis","Sandviç","شطيرة","ساندویچ"],
    ["orange","橙子","Naranja","Orange","Orange","オレンジ","오렌지","Laranja","Апельсин","Jeruk","Portakal","برتقال","پرتقال"],
    ["broccoli","西兰花","Brócoli","Brokkoli","Brocoli","ブロッコリー","브로콜리","Brócolis","Брокколи","Brokoli","Brokoli","بروكلي","کلم بروکلی"],
    ["carrot","胡萝卜","Zanahoria","Karotte","Carotte","ニンジン","당근","Cenoura","Морковь","Wortel","Havuç","جزر","هویج"],
    ["hot dog","热狗","Hot dog","Hotdog","Hot-dog","ホットドッグ","핫도그","Cachorro-quente","Хот-дог","Hot dog","Sosisli sandviç","هوت دوغ","هات‌داگ"],
    ["pizza","披萨","Pizza","Pizza","Pizza","ピザ","피자","Pizza","Пицца","Piza","Pizza","بيتزا","پیتزا"],
    ["donut","甜甜圈","Dona","Donut","Beignet","ドーナツ","도넛","Rosquinha","Пончик","Donat","Donut","دونات","دونات"],
    ["cake","蛋糕","Pastel","Kuchen","Gâteau","ケーキ","케이크","Bolo","Торт","Kue","Pasta","كعكة","کیک"],
    ["chair","椅子","Silla","Stuhl","Chaise","椅子","의자","Cadeira","Стул","Kursi","Sandalye","كرسي","صندلی"],
    ["couch","沙发","Sofá","Sofa","Canapé","ソファ","소파","Sofá","Диван","Sofa","Kanepe","أريكة","مبل"],
    ["potted plant","盆栽","Planta en maceta","Topfpflanze","Plante en pot","鉢植え","화분","Planta em vaso","Растение в горшке","Tanaman dalam pot","Saksı bitkisi","نبات في أصيص","گیاه گلدانی"],
    ["bed","床","Cama","Bett","Lit","ベッド","침대","Cama","Кровать","Tempat tidur","Yatak","سرير","تخت"],
    ["dining table","餐桌","Mesa de comedor","Esstisch","Table à manger","食卓","식탁","Mesa de jantar","Обеденный стол","Meja makan","Yemek masası","طاولة طعام","میز ناهارخوری"],
    ["toilet","马桶","Inodoro","Toilette","Toilettes","便器","변기","Vaso sanitário","Унитаз","Kloset","Klozet","مرحاض","توالت"],
    ["tv","电视","Televisor","Fernseher","Téléviseur","テレビ","텔레비전","Televisor","Телевизор","Televisi","Televizyon","تلفاز","تلویزیون"],
    ["laptop","笔记本电脑","Computadora portátil","Laptop","Ordinateur portable","ノートパソコン","노트북","Notebook","Ноутбук","Laptop","Dizüstü bilgisayar","حاسوب محمول","لپ‌تاپ"],
    ["mouse","鼠标","Ratón","Maus","Souris","マウス","마우스","Mouse","Мышь","Tetikus","Fare","فأرة","ماوس"],
    ["remote","遥控器","Control remoto","Fernbedienung","Télécommande","リモコン","리모컨","Controle remoto","Пульт","Pengendali jarak jauh","Uzaktan kumanda","جهاز تحكم عن بعد","کنترل از راه دور"],
    ["keyboard","键盘","Teclado","Tastatur","Clavier","キーボード","키보드","Teclado","Клавиатура","Papan ketik","Klavye","لوحة مفاتيح","صفحه‌کلید"],
    ["cell phone","手机","Teléfono celular","Mobiltelefon","Téléphone portable","携帯電話","휴대전화","Celular","Мобильный телефон","Ponsel","Cep telefonu","هاتف محمول","تلفن همراه"],
    ["microwave","微波炉","Microondas","Mikrowelle","Micro-ondes","電子レンジ","전자레인지","Micro-ondas","Микроволновая печь","Microwave","Mikrodalga fırın","ميكروويف","مایکروویو"],
    ["oven","烤箱","Horno","Backofen","Four","オーブン","오븐","Forno","Духовка","Oven","Fırın","فرن","فر"],
    ["toaster","烤面包机","Tostadora","Toaster","Grille-pain","トースター","토스터","Torradeira","Тостер","Pemanggang roti","Ekmek kızartma makinesi","محمصة خبز","توستر"],
    ["sink","水槽","Fregadero","Spüle","Évier","流し台","싱크대","Pia","Раковина","Bak cuci","Lavabo","حوض غسيل","سینک"],
    ["refrigerator","冰箱","Refrigerador","Kühlschrank","Réfrigérateur","冷蔵庫","냉장고","Geladeira","Холодильник","Kulkas","Buzdolabı","ثلاجة","یخچال"],
    ["book","书","Libro","Buch","Livre","本","책","Livro","Книга","Buku","Kitap","كتاب","کتاب"],
    ["clock","时钟","Reloj","Uhr","Horloge","時計","시계","Relógio","Часы","Jam","Saat","ساعة","ساعت"],
    ["vase","花瓶","Florero","Vase","Vase","花瓶","꽃병","Vaso","Ваза","Vas","Vazo","مزهرية","گلدان"],
    ["scissors","剪刀","Tijeras","Schere","Ciseaux","はさみ","가위","Tesoura","Ножницы","Gunting","Makas","مقص","قیچی"],
    ["teddy bear","泰迪熊","Oso de peluche","Teddybär","Ours en peluche","テディベア","곰 인형","Urso de pelúcia","Плюшевый медведь","Boneka beruang","Oyuncak ayı","دب محشو","خرس عروسکی"],
    ["hair drier","吹风机","Secadora de cabello","Haartrockner","Sèche-cheveux","ヘアドライヤー","헤어드라이어","Secador de cabelo","Фен","Pengering rambut","Saç kurutma makinesi","مجفف شعر","سشوار"],
    ["toothbrush","牙刷","Cepillo de dientes","Zahnbürste","Brosse à dents","歯ブラシ","칫솔","Escova de dentes","Зубная щётка","Sikat gigi","Diş fırçası","فرشاة أسنان","مسواک"]
]

const classesByName = new Map(names.map(row => [row[0], row]))

export function detectionClassLabel(label, locale) {
    // Open Images has two separate labels for the animal and the computer accessory.
    if (label === 'Mouse') return locale === 'zh-CN' || locale === 'zh-TW' ? '老鼠' : label
    const row = classesByName.get(String(label).trim().toLowerCase())
    if (!row) return label
    const directIndex = locales.indexOf(locale)
    if (directIndex !== -1) return row[directIndex]
    if (locale === 'zh-TW') {
        return phraseCatalog['zh-TW']?.[row[1]] || row[1]
    }
    const alias = localeColumnAliases[locale]
    if (alias) {
        const aliasIndex = locales.indexOf(alias)
        if (aliasIndex !== -1) return row[aliasIndex]
    }
    const translated = phraseCatalog[locale]?.[row[1]]
    if (translated) return translated
    return row[0]
}

// Keep the literal query for user-defined names and also match the displayed YOLO label.
export function detectionClassForSearch(query, locale) {
    const term = String(query || '').trim().toLowerCase()
    if (!term || classesByName.has(term)) return undefined
    return names.find(([key]) => detectionClassLabel(key, locale).toLowerCase() === term)?.[0]
}
