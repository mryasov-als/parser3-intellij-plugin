@CLASS
TestType_1811

@OPTIONS
locals

@auto[]
$self.field_1812[field_1813]


@create[options]
^if(!($options is 'hash')){
	$options[
		$.name[$options]
	]
}
$self.options[^hash::create[$options]]
$self.field_1814[^hash::create[]]
$self.field_1815[
	$.info(0)
	$.field_1816(0)
	$.field_687(0)
]

^void:sql{TestType_1817 TestType_1818 IF NOT EXISTS `${self.field_1812}` (
`id` int(10) TestType_1819 NOT NULL TestType_1820,
`field_1791` field_1821 NOT NULL,
`field_1792` field_1821 NOT NULL,
`field_607` field_1822(10,6) NOT NULL,
`name` field_1823(1025) TestType_1824 field_1825 NOT NULL,
`data` field_1826 TestType_1827 SET field_1828 TestType_1824 field_1829 NOT NULL TestType_1830 (field_1831(`data`)),
^self.field_1815.foreach[field_1166;]{
	`${field_1166}field_1832` int(10) TestType_1819 NOT NULL,
}
`field_1833` field_1826 TestType_1827 SET field_1828 TestType_1824 field_1829 DEFAULT NULL TestType_1830 (field_1831(`field_1833`)),
TestType_1834 TestType_1835 (`id`)
) TestType_1836=TestType_1837 DEFAULT TestType_1838=field_1828 TestType_1824=field_1825}


$stack[^reflection:stack[]]
^self.field_1186[
	$.stack[
		$.name[$stack.2.name]
		$.file[$stack.2.file]
		$.line[$stack.2.line]
	]
]

@add[name;data]
$result[^self.field_1839[info;$name;$data]]

@push[name;data]
$result[^self.field_1839[info;$name;$data]]

@info[name;data]
$result[^self.field_1839[info;$name;$data]]

@field_1816[name;data]
$result[^self.field_1839[field_1816;$name;$data]]

@field_687[name;data]
$result[^self.field_1839[field_687;$name;$data]]

@field_1186[name;data]
$result[^self.field_1839[field_1186;$name;$data]]

@field_1839[type;name;data]
^if($name is 'hash' && !def $data){
	$data[$name]
	$name[]
}
$field_1840[
	$.type[$type]
	$.field_1841[^self.field_1842[]]
	$.name[$name]
	^if($data){
		$.data[$data]
	}
]
^if(^self.field_1815.contains[$type]){
	^self.field_1815.[$type].inc[]
}
$self.field_1814.[^self.field_1814._count[]][$field_1840]
$result[]

@exec[field_238]
^try{
	$field_238
	^self.field_1843[]
}{
	$self.field_1844[$field_46]
	^self.field_1843[]
}

@field_1843[]
$field_686(^self.field_1814._count[] > 1 || $self.field_1844)
^if(!$field_686){^return[]}
$last[^self.field_1842[]]
^void:sql{insert into `${self.field_1812}` set
	^self.field_1815.foreach[k;v]{
		`${k}field_1832` = $v,
	}
	^if($self.field_1844){field_1833 = '^taint[sql][^json:string[$self.field_1844]]',}
	field_1791 = '$self.field_1845.sql',
	field_1792 = '$last.sql',
	field_607 = '^self.field_1846[$last;$self.field_1845]',
	name = '^taint[sql][$self.options.name]',
	data = '^taint[sql][^json:string[$self.field_1814]]'
}


@field_1842[]
$r[$status:rusage]
$field_1847[$r.tv_usec]
$now[^date::now[]]
^while(^field_1847.length[] < 6){$field_1847[0${field_1847}]}
$field_87[
	$.sql[^now.sql-string[].$field_1847]
	$.field_607[^now.unix-timestamp[].$field_1847]
]
^if(!$self.field_1845){$self.field_1845[^hash::create[$field_87]]}
^if($self.field_1848){
	$field_87.field_1849[^self.field_1846[$field_87;$self.field_1848]]
}
$self.field_1848[^hash::create[$field_87]]
$result[^hash::create[$field_87]]

@field_1846[field_1850;field_1851]
$field_690($field_1850.field_607 - $field_1851.field_607)
$field_1852[^math:trunc($field_690)]
$field_1847[^math:frac($field_690)]
$field_1847[^field_1847.mid(2)]
^field_130[field_1847:"$field_1847"]
^if(^field_1847.length[] > 6){$field_1847[^field_1847.left(6)]}
^while(^field_1847.length[] < 6){$field_1847[0${field_1847}]}
$result[${field_1852}.$field_1847]
^field_130[
	$.field_1850[$field_1850]
	$.field_1851[$field_1851]
	$.field_690[$field_690]
	$.field_1847[$field_1847]
	$.result[$result]
]
