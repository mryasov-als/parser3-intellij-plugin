@CLASS
TestType_1853

@OPTIONS
locals

@auto[]
^use[TestType_1854.p]
$self.TestType_1854[^TestType_1854::create[]]
$self.field_661[field_1855]

@create[options]
^if(!($options is 'hash')){
	$options[^hash::create[]]
}
^if(def $options.field_661){
	$self.field_661[$options.field_661]
}

@field_1856[]
$self.field_1857(true)

@curl[uri;data]
$uri[^uri.trim[field_1858;/]]
^if(^uri.pos[?] == -1){
	$uri[$uri/?field_661=$self.field_661]
}{
	$uri[${uri}&field_661=$self.field_661]
}
$field_24[https://field_848.field_1859.field_1205/field_50/$uri]
$field_1860(false)
^if($env:REMOTE_ADDR eq 'test_address' && !$self.field_1857){$field_24[http://field_848.field_1861/field_50/$uri] $field_1860(true)}
^if($MAIN:TestType_1862 && !$self.field_1857){$field_24[http://field_848.field_1861/field_50/$uri] $field_1860(true)}
$options[
	$.field_24[$field_24]
	$.field_38(0)
	$.field_39(30)
]
^options.add[$data]

^if($field_1860){
	$options.field_49[field_1806]
	$options.field_51[1256]
}


^try{
	$f[^curl:load[$options]]
	$result[^json:parse[^taint[as-is][$f.text]]]
}{
	^if($env:REMOTE_ADDR ne 'test_address'){
		$field_24[^field_24.replace[$self.field_661;***]]
		$options.field_24[^options.field_24.replace[$self.field_661;***]]
	}
	^field_44[
		$.[field_1863][
			$.field_24[$field_24]
			$.options[$options]
			$.status[$f.status]
			$.text[$f.text]
		]
	]
}

@field_33[uri]
$result[^self.curl[$uri]]

@update[type;id;data;files]
^if(!($files is 'hash')){$files[^hash::create[]]}
$result[^self.curl[$type/$id;
	$.field_48[
		$files
		$.data[^json:string[$data]]
	]
]]

@add[type;data;files]
^if(!($files is 'hash')){$files[^hash::create[]]}
$result[^self.curl[$type;
	$.field_48[
		$files
		$.data[^json:string[$data]]
	]
]]

@field_283[type]
$result[^self.curl[$type]]

@field_1864[name]
$name[^name.match[\s+][g]{ }]
$name[^name.trim[]]
$t[^name.split[ ;field_1695]]
$result[
	$.field_1865[]
	$.field_1866[]
	$.field_1867[]
]
^if(def $t.2){
	$result.field_1865[$t.0]
	$result.field_1867[$t.1]
	$result.field_1866[$t.2]
}{
	$result.field_1865[$t.0]
    $result.field_1866[$t.1]
}


@field_1868[data]
$field_1869[^self.field_1870[$data;1]]
$result[^self.add[field_1805;$field_1869]]

@field_1871[id;data]
$field_1869[^self.field_1870[$data]]
$result[^self.update[field_1805;$id;$field_1869]]

@field_1870[data;field_1872]
$field_1869[^hash::create[$data]]
^if(def $field_1869.field_1651){
	$field_1869.field_1650[^self.field_1873[$field_1869.field_1651;$field_1872]]
	^field_1869.delete[field_1651]
}
^if(def $field_1869.field_1874){
	$field_1869.field_1875[^self.field_1876[$field_1869.field_1874;$field_1872]]
	^field_1869.delete[field_1874]
}
^if(^field_1869.contains[field_751] && $field_1869.field_751 is 'string'){
	$field_1869.field_751[^self.field_1877[$field_1869.field_751]]
}
^if(def $field_1869.name && !def $field_1869.field_1865){
	$field_1878[^self.field_1864[$field_1869.name]]
	^field_1869.add[$field_1878]
	^field_1869.delete[$name]
}

^if(def $field_1869.field_1879){
	$field_1869.field_1880[$field_1869.field_1879]
	^field_1869.delete[field_1879]
}

$result[$field_1869]

@field_1881[data]
$field_1869[^self.field_1882[$data]]
$result[^self.add[field_1880;$field_1869]]

@field_1883[id;data]
$field_1869[^self.field_1882[$data]]
$result[^self.update[field_1880;$id;$field_1869]]

@field_1882[data]
$field_1869[^hash::create[$data]]
^if(^field_1869.contains[field_751] && $field_1869.field_751 is 'string'){
	$field_1869.field_751[^self.field_1877[$field_1869.field_751]]
}
$result[$field_1869]


@field_1884[data;files]
$field_1869[^self.field_1885[$data]]
$result[^self.add[field_1886;$field_1869;$files]]

@field_1887[id;data;files]
$field_1869[^self.field_1885[$data;1]]
$result[^self.update[field_1886;$id;$field_1869;$files]]

@field_1888[data]
$data.type[field_700]
$result[^self.field_1884[$data]]

@field_1889[id;data]
$data.type[field_700]
$result[^self.field_1887[$id;$data]]


@field_1885[data;field_1890]
$field_1869[^hash::create[$data]]
^if(def $field_1869.field_698){
	$field_1869.field_1891[$field_1869.field_698]
	^field_1869.delete[field_698]
}
^if(def $field_1869.field_699){
	$field_1869.field_1880[$field_1869.field_699]
	^field_1869.delete[field_699]
}
^if(def $field_1869.field_1879){
	$field_1869.field_1880[$field_1869.field_1879]
	^field_1869.delete[field_1879]
}

^if(def $field_1869.field_697){
	^if(!$field_1869.field_1892){
		$field_1869.field_1892[^hash::create[]]
	}
	^field_1869.field_1892.add[
		$.[$field_1869.field_697][]
	]
	^field_1869.delete[field_697]
}
^if(!def $field_1869.type && !def $field_1890){$field_1869.type[field_1893]}
^if(def $field_1869.field_700){
	$field_1869.field_1611[$field_1869.field_700]
	^field_1869.delete[field_700]
}
^if(def $field_1869.text){
	$field_1869.field_1611[$field_1869.text]
	^field_1869.delete[text]
}

^if(def $field_1869.dt){
	$dt[^date::create[$field_1869.dt]]
	$dt[^dt.sql-string[]]
	$field_1869.dt[$dt]
	$field_1869.field_695[^dt.mid(0;10)]
	^if(^field_1869.dt.mid(11;5) ne '00:00'){
		$field_1869.field_696[^dt.mid(11;5)]
	}
	^field_1869.delete[dt]
}

^if(def $field_1869.user_id){
	$field_1869.field_192[$field_1869.user_id]
	^field_1869.delete[user_id]
}
^if(def $field_1869.field_1894){
    $field_1869.field_192[$field_1869.field_1894]
    ^field_1869.delete[field_1894]
}

^if($field_1869.field_1895){
	$field_1869.field_1896[^hash::create[$field_1869.field_1895]]
	^field_1869.delete[field_1895]
}

^if(def $field_1869.field_1897){
	$field_1869.field_1898[$field_1869.field_1897]
	^field_1869.delete[field_1897]
}

^if($field_1869.field_1896){
	^if(!def $field_1869.field_192){
		$keys[^field_1869.field_1896.keys[]]
		$field_1869.field_192[$keys.field_661]
	}
	^if(def $field_1869.field_192 && ^field_1869.field_1896.contains[$field_1869.field_192]){
		^field_1869.field_1896.delete[$field_1869.field_192]
	}
}

^if(^field_1869.contains[field_1899] && $field_1869.field_1899 is 'string'){$field_1869.field_1899[^self.field_1877[$field_1869.field_1899]]}
^if(^field_1869.contains[field_1900] && $field_1869.field_1900 is 'string'){$field_1869.field_1900[^self.field_1877[$field_1869.field_1900]]}
^if(^field_1869.contains[field_1901] && $field_1869.field_1901 is 'string'){$field_1869.field_1901[^self.field_1877[$field_1869.field_1901]]}

^if(!$field_1869.field_1899){$field_1869.field_1899[^hash::create[]]}
^if(!$field_1869.field_1900){$field_1869.field_1900[^hash::create[]]}
^if(!$field_1869.field_1901){$field_1869.field_1901[^hash::create[]]}

^if(^field_1869.contains[field_1891]){
	$field_1869.field_1899.[$field_1869.field_1891][]
	^field_1869.delete[field_1891]
}
^if(^field_1869.contains[field_1898]){
	$field_1869.field_1900.[$field_1869.field_1898][]
	^field_1869.delete[field_1898]
}
^if(^field_1869.contains[field_1880]){
	$field_1869.field_1901.[$field_1869.field_1880][]
	^field_1869.delete[field_1880]
}
^if(!$field_1869.field_1899){^field_1869.delete[field_1899]}
^if(!$field_1869.field_1900){^field_1869.delete[field_1900]}
^if(!$field_1869.field_1901){^field_1869.delete[field_1901]}

$result[$field_1869]

@field_1902[data]
$field_1869[^self.field_1903[$data]]
$result[^self.add[field_1891;$field_1869]]

@field_1904[id;data]
$field_1869[^self.field_1903[$data]]
$result[^self.update[field_1891;$id;$field_1869]]


@field_1903[data]
$field_1869[^hash::create[$data]]
^if(def $field_1869.field_751 && $field_1869.field_751 is 'string'){
	$field_1869.field_751[^self.field_1877[$field_1869.field_751]]
}
^if(def $field_1869.type && $field_1869.type is 'string'){
	$field_1869.type[^self.field_1877[$field_1869.type]]
}
^if(def $field_1869.field_697){
	$field_1869.field_1805[$field_1869.field_697]
	^field_1869.delete[field_697]
}
^if(def $field_1869.field_699){
	$field_1869.field_1880[$field_1869.field_699]
	^field_1869.delete[field_699]
}
^if(def $field_1869.field_1879){
	$field_1869.field_1880[$field_1869.field_1879]
	^field_1869.delete[field_1879]
}
^if(def $field_1869.user_id){
	$field_1869.field_192[$field_1869.user_id]
	^field_1869.delete[user_id]
}
^if(def $field_1869.field_1894){
	$field_1869.field_192[$field_1869.field_1894]
	^field_1869.delete[field_1894]
}
^if(def $field_1869.field_1905){
	$field_1869.field_1906[$field_1869.field_1905]
	^field_1869.delete[field_1905]
}
^if(def $field_1869.field_1907){
	$field_1869.group[$field_1869.field_1907]
	^field_1869.delete[field_1907]
}
^if(def $field_1869.field_1908){
	$field_1869.group[$field_1869.field_1908]
    ^field_1869.delete[field_1908]
}
^if(def $field_1869.field_1906 && !def $field_1869.group){
	$field_1869.group[^self.field_1909[$field_1869.field_1906]]
}
^if(def $field_1869.field_1910){
	$field_1869.field_1911[$field_1869.field_1910]
    ^field_1869.delete[field_1910]
}

$result[$field_1869]

@field_1877[s]
$result[^hash::create[]]
$t[^s.split[,]]
^t.menu{
# Тестовый комментарий
	$result.[$t.field_759][]
}

@field_1873[s;field_1872]
$result[^hash::create[]]
$t[^s.split[,]]
^t.menu{
	$result.[^result._count[]][
		$.field_633[$t.field_759]
		^if(def $field_1872){$.type[field_1912]}
	]
}

@field_1876[s;field_1872]
$result[^hash::create[]]
$t[^s.split[,]]
^t.menu{
	$result.[^result._count[]][
		$.field_762[$t.field_759]
		^if(def $field_1872){$.type[field_1912]}
	]
}

@field_1909[field_1905]
$data[^self.TestType_1854.field_33[field_786=field_1913]]
$result[$data.[$field_1905]]


@delete[type;id]
$result[^self.curl[$type/$id;
	$.field_31[DELETE]
]]

@field_1914[id]
$result[^self.delete[field_1886;$id]]


@field_1915[data]
$field_1869[^self.field_1916[$data]]
$result[^self.add[field_1898;$field_1869]]

@field_1917[id;data]
$field_1869[^self.field_1916[$data]]
$result[^self.update[field_1898;$id;$field_1869]]

@field_1916[data;field_1872]
$field_1869[^hash::create[$data]]
^if(def $field_1869.user_id){
	$field_1869.field_192[$field_1869.user_id]
	^field_1869.delete[user_id]
}
^if(def $field_1869.field_1894){
	$field_1869.field_192[$field_1869.field_1894]
	^field_1869.delete[field_1894]
}
^if(def $field_1869.field_1918){
	$field_1869.field_1919[$field_1869.field_1918]
	^field_1869.delete[field_1918]
}

$result[$field_1869]
